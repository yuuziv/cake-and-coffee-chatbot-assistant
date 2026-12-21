import { passwordHint } from "./passwordPolicy";
import { useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Link } from "react-router";
import { Art, Frame, Paper } from "../cozyV2/Art";
import { PageTitle } from "../../app/PageTitle";
import { useSession } from "../../shared/session/sessionContext";
import { acceptedMessage } from "./recoveryApi";
import { detachRecoveryCredential, recoveryCredential, validRecoveryEmail, validRecoveryPassword, recoveryLinkRevision, subscribeRecoveryLink } from "./recoveryToken";
import { useRecoveryAction } from "./useRecoveryAction";

type RecoveryScreen = "verify" | "forgot" | "reset";
export function RecoveryPage({ screen }: { screen: RecoveryScreen }) {
  const revision = useSyncExternalStore(subscribeRecoveryLink, recoveryLinkRevision);
  return <RecoveryForm key={revision} screen={screen} />;
}
function RecoveryForm({ screen }: { screen: RecoveryScreen }) {
  const purpose = screen === "verify" ? "verification" : "reset";
  const credential = useRef(recoveryCredential(purpose));
  const [link] = useState(() => {
    const initial = recoveryCredential(purpose);
    return { present: !!initial?.token, invalid: !!initial?.invalid };
  });
  const confirming = screen === "reset" || link.present;
  const invalid = link.invalid || screen === "reset" && !link.present;
  const alive = useRef(false);
  const session = useSession();
  const action = useRecoveryAction();
  const form = useRef<HTMLFormElement>(null);
  const notice = useRef<HTMLParagraphElement>(null);
  const [strengthHint, setStrengthHint] = useState("");
  const [validation, setValidation] = useState("");
  const reset = screen !== "verify";
  const title = screen === "forgot" ? "Quên mật khẩu" : reset ? "Đặt lại mật khẩu" : confirming ? "Xác minh email" : "Yêu cầu xác minh email";
  const unavailable = session.status !== "success" || session.busy || action.busy;
  useEffect(() => {
    alive.current = true;
    const initial = credential.current;
    detachRecoveryCredential(purpose);
    return () => {
      alive.current = false;
      // StrictMode's effect replay must not destroy the live credential; real navigation must.
      queueMicrotask(() => { if (!alive.current && initial) initial.token = ""; });
    };
  }, [purpose]);
  useEffect(() => { if (validation || action.message || action.done) notice.current?.focus(); }, [validation, action.message, action.done]);
  const clearSecrets = () => { if (credential.current) credential.current.token = ""; form.current?.reset(); };
  return (
    <Frame page={3}>
      <PageTitle title={title} />
      <div className="cozy-v2-auth cozy-v2-recovery">
        <Art id="A03-window-book" className="cozy-v2-auth-art" eager />
        <Paper kind="gallery" className="cozy-v2-auth-form">
          <Art id="S06-coral-bow" className="cozy-v2-bow" eager />
          <h1 data-route-heading tabIndex={-1}>{title}</h1>
          <Art id="S08-flower-divider" className="cozy-v2-auth-divider" />
          <p>{confirming
            ? reset ? "Nhập mật khẩu mới và xác nhận để sử dụng liên kết một lần. Thao tác không tự đăng nhập." : "Chỉ khi bạn bấm xác nhận, hệ thống mới sử dụng liên kết xác minh một lần. Thao tác không tự đăng nhập."
            : "Nhập email để yêu cầu liên kết. Phản hồi không cho biết địa chỉ có tài khoản hay email đã được gửi."}</p>
          {invalid && <p role="alert">Liên kết bị thiếu hoặc không đúng định dạng. Vui lòng yêu cầu liên kết mới.</p>}
          {session.status === "pending" || session.busy ? <p role="status">Đang kiểm tra phiên…</p> : session.status === "error" ? <p role="alert">Chưa xác nhận được phiên. Vui lòng tải lại trang trước khi tiếp tục.</p> : null}
          {action.done ? <p ref={notice} tabIndex={-1} role="status">{confirming
            ? reset ? "Máy chủ xác nhận đã đặt lại mật khẩu. Vui lòng đăng nhập bằng mật khẩu mới." : "Máy chủ xác nhận đã xác minh email. Bạn có thể quay lại đăng nhập."
            : acceptedMessage}</p> : (
            (!confirming || link.present) && <form ref={form} aria-label={title} noValidate onSubmit={event => {
              event.preventDefault();
              if (unavailable || action.attempted) return;
              setValidation("");
              const data = new FormData(event.currentTarget);
              if (!confirming) {
                const email = String(data.get("email") ?? "").trim();
                if (!validRecoveryEmail(email)) { setValidation("Vui lòng nhập email hợp lệ, tối đa 254 ký tự ASCII."); return; }
                void action.run(reset ? "password-reset/request" : "email-verification/request", { email }, clearSecrets);
              } else {
                const token = credential.current?.token;
                if (!token) return;
                const newPassword = String(data.get("newPassword") ?? "");
                if (reset && !validRecoveryPassword(newPassword)) { setValidation("Mật khẩu không rỗng và tối đa kỹ thuật 4096 byte UTF-8."); return; }
                if (reset && newPassword !== String(data.get("confirmPassword") ?? "")) { setValidation("Mật khẩu xác nhận chưa khớp."); return; }
                void action.run(reset ? "password-reset/confirm" : "email-verification/confirm", { token, ...(reset ? { newPassword } : {}) }, clearSecrets);
              }
            }}>
              {!confirming && <label>Email<input name="email" type="email" autoComplete="email" required maxLength={254} disabled={action.busy} /></label>}
              {confirming && reset && <>
                <label>Mật khẩu mới<input name="newPassword" type="password" autoComplete="new-password" onChange={e => setStrengthHint(passwordHint(e.target.value))} required minLength={1} maxLength={4096} disabled={action.busy || action.attempted} aria-describedby="recovery-password-policy" /></label>
                <label>Xác nhận mật khẩu mới<input name="confirmPassword" type="password" autoComplete="new-password" required minLength={1} maxLength={4096} disabled={action.busy || action.attempted} /></label>
                <p id="recovery-password-policy">Chính sách tạm thời: không rỗng; nên dùng cụm mật khẩu dài. Giới hạn kỹ thuật 4096 byte UTF-8.</p><p role="status">{strengthHint}</p>
              </>}
              <button className="button button--primary" disabled={unavailable || action.attempted}>
                {action.busy ? "Đang xử lý…" : confirming ? reset ? "Xác nhận mật khẩu mới" : "Xác nhận email" : "Yêu cầu liên kết"}
              </button>
            </form>
          )}
          {(validation || action.message) && <p ref={notice} tabIndex={-1} role="alert">{validation || action.message}</p>}
          <nav className="cozy-v2-recovery-links" aria-label="Hỗ trợ tài khoản">
            {(confirming || invalid) && <Link reloadDocument to={reset ? "/forgot-password" : "/verify-email"}>Yêu cầu liên kết mới</Link>}
            <Link to="/login">Về đăng nhập</Link>
          </nav>
        </Paper>
      </div>
    </Frame>
  );
}
