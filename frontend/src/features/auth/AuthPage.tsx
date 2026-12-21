import {employeeEntry,loginDestination} from "./loginDestination";
import { validPassword, passwordHint } from "./passwordPolicy";
import { Art, Frame, Paper } from "../cozyV2/Art";
import { safeNext } from "./safeNext";
import { Navigate, useNavigate, useSearchParams } from "react-router";
import { useEffect, useRef, useState } from "react";
import { Link } from "react-router";
import { PageTitle } from "../../app/PageTitle";
import { useSession } from "../../shared/session/sessionContext";
import { ApiError } from "../../shared/api/http";
import { useIdentityAction } from "./useIdentityAction";
export function LegacyStaffLogin() {
  const [params] = useSearchParams();
  const next = safeNext(params.get("next"));
  return <Navigate replace to={next ? "/login?" + new URLSearchParams({ next }) : "/login"} />;
}

export function AuthPage({ register = false }: { register?: boolean }) {
  const session = useSession();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get("next"));
  const action = useIdentityAction();
  const [redirecting,setRedirecting]=useState(false);
  const transition=useRef<AbortController|null>(null);
  useEffect(()=>()=>transition.current?.abort(),[]);
  const form = useRef<HTMLFormElement>(null);
  const [accepted, setAccepted] = useState(false);
  const [strengthHint, setStrengthHint] = useState("");
  const [validation, setValidation] = useState("");
  const title = register ? "Đăng ký" : "Đăng nhập";
  return (
    <Frame page={register ? 4 : 3}>
      <PageTitle title={title} />
      <div
        className={`cozy-v2-auth ${register ? "cozy-v2-auth--register" : ""}`}
      >
        <Art
          id={register ? "A04-register-still-life" : "A03-window-book"}
          className="cozy-v2-auth-art"
          eager
        />
        <Paper
          kind={register ? "notebook" : "gallery"}
          className="cozy-v2-auth-form"
        >
          <Art id="S06-coral-bow" className="cozy-v2-bow" eager />
          <h1 data-route-heading tabIndex={-1}>
            {register ? "Ghé lại nhà mình nhé" : "Mừng bạn trở lại"}
          </h1>
          <Art id="S08-flower-divider" className="cozy-v2-auth-divider" />
          <p>
            {register
              ? "Tạo tài khoản để lưu những lựa chọn bạn yêu thích."
              : "Một góc quen, một chút ngọt ngào đang đợi."}
          </p>
          {session.status === "pending" ? (
            <p role="status">Đang kiểm tra phiên…</p>
          ) : session.status === "error" ? (
            <p role="alert">
              Chưa xác nhận được phiên. Vui lòng tải lại trang.
            </p>
          ) : redirecting ? (<p role="status">Đang mở không gian làm việc…</p>) : session.identity ? (
            <>
              <p>Bạn đang đăng nhập với tên {session.identity.displayName}.</p>
              {employeeEntry(session.identity) && <Link to="/backoffice" replace>Mở Back-office</Link>}
              <Link to="/">Về trang chủ</Link>
              <button type="button" className="button" disabled={action.busy} onClick={() => void action.run("logout")}>Đổi tài khoản</button>
            </>
          ) : accepted ? (
            <p role="status">
              Yêu cầu đã được tiếp nhận. Tài khoản cần được xác minh trước khi
              đăng nhập; phản hồi này chưa xác nhận email đã được gửi.
            </p>
          ) : (
            <form
              aria-label={title}
              ref={form}
              onSubmit={(event) => {
                event.preventDefault();
                setValidation("");
                const data = new FormData(event.currentTarget);
                const email = String(data.get("email") ?? "").trim();
                const password = String(data.get("password") ?? "");
                const displayName = String(
                  data.get("displayName") ?? "",
                ).trim();
                if (
                  register &&
                  password !== String(data.get("confirmPassword") ?? "")
                ) {
                  setValidation("Mật khẩu xác nhận chưa khớp.");
                  return;
                }
                if (
                  !validPassword(password) ||
                  (register && !displayName)
                ) {
                  setValidation(
                    "Tên không được để trống; mật khẩu không rỗng và tối đa kỹ thuật 4096 byte UTF-8.",
                  );
                  return;
                }
                void action
                  .run(register ? "register" : "login", {
                    email,
                    password,
                    ...(register ? { displayName } : {}),
                  })
                  .then(async (ok) => {
                    if (ok) {
                      form.current?.reset();
                      if (register) setAccepted(true);
                      else {
                        setRedirecting(true);const control=new AbortController();transition.current=control;
                        try {const target=await loginDestination(action.loginIdentity.current,next,control.signal);if(!control.signal.aborted){
                          navigate(target, {replace:true,state:{cafeLoading:true}});
                        }}
                        catch {if(!control.signal.aborted){setRedirecting(false);setValidation("Chưa xác nhận được trang tiếp theo. Vui lòng kiểm tra lại phiên.");}}
                      }
                    }
                  });
              }}
            >
              {register && (
                <label>
                  Tên hiển thị
                  <input
                    name="displayName"
                    placeholder="Nhập tên hiển thị"
                    autoComplete="nickname"
                    required
                    maxLength={120}
                    disabled={action.busy}
                  />
                </label>
              )}
              <label>
                Email
                <input
                  name="email"
                  placeholder="Nhập email của bạn"
                  type="email"
                  autoComplete="username"
                  required
                  maxLength={254}
                  disabled={action.busy}
                />
              </label>
              <label>
                Mật khẩu
                <input
                  name="password"
                  placeholder="Nhập mật khẩu của bạn"
                  type="password"
                  autoComplete={register ? "new-password" : "current-password"}
                  onChange={e => setStrengthHint(passwordHint(e.target.value))}
                  required
                  minLength={1}
                  maxLength={4096}
                  disabled={action.busy}
                />
              </label>
              {register && (
                <label>
                  Xác nhận mật khẩu
                  <input
                    name="confirmPassword"
                    placeholder="Nhập lại mật khẩu"
                    type="password"
                    autoComplete="new-password"
                    required
                    minLength={1}
                    maxLength={4096}
                    disabled={action.busy}
                  />
                </label>
              )}
              {register && <><p>Chính sách tạm thời: không bắt buộc cấu trúc hay độ dài tối thiểu ngoài không rỗng. Giới hạn kỹ thuật 4096 byte UTF-8.</p><p role="status">{strengthHint}</p></>}
              <button className="button button--primary" disabled={action.busy}>
                {action.busy ? "Đang xử lý…" : title}
              </button>
              <Link to={register ? "/login" : "/register"}>
                {register ? "Đã có tài khoản? Đăng nhập" : "Tạo tài khoản mới"}
              </Link>
            </form>
          )}
          <nav className="cozy-v2-recovery-links" aria-label="Hỗ trợ tài khoản">
            {!register && <Link to="/forgot-password">Quên mật khẩu?</Link>}
            <Link to="/verify-email">Yêu cầu xác minh email</Link>
          </nav>
          {(validation || action.error != null) && (
            <p role="alert">
              {validation ||
                (action.error instanceof ApiError && action.error.status === 413
                  ? "Dữ liệu vượt giới hạn kỹ thuật: mật khẩu 4096 byte UTF-8, JSON 64 KiB."
                  : action.error instanceof ApiError && action.error.status === 401
                  ? "Email hoặc mật khẩu chưa đúng."
                  : "Chưa thể hoàn tất yêu cầu. Kiểm tra trạng thái phiên trước khi thử lại.")}
            </p>
          )}
        </Paper>
      </div>
    </Frame>
  );
}
