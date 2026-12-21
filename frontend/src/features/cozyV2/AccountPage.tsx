import { useState } from "react";
import { TextField } from "../../shared/ui/TextField";
import { CustomerAccountLayout } from "./CustomerAccountNav";
import { useSession } from "../../shared/session/sessionContext";
import { useIdentityAction } from "../auth/useIdentityAction";
import { Art, Frame, Title, Paper } from "./Art";
import { CustomerGate } from "./CustomerGate";
function Profile() {
  const { identity } = useSession(),
    action = useIdentityAction();
  const [feedback, setFeedback] = useState<{ text: string; error: boolean } | null>(null);
  const [nameError, setNameError] = useState("");
  const [revision, setRevision] = useState(0);
  if (!identity) return null;
  return (
    <CustomerAccountLayout>
      <Paper className="customer-profile">
        <h2>Thông tin tài khoản</h2>
        <div className="customer-profile-body">
          <Art id="A09-avatar-cat" className="customer-profile-avatar" eager />
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const name = String(
                new FormData(e.currentTarget).get("displayName") ?? "",
              ).trim();
              setFeedback(null);
              setNameError("");
              if (!name) {
                setNameError("Tên không được để trống.");
                return;
              }
              void action
                .run("profile", {
                  displayName: name,
                  version: identity.version,
                })
                .then((ok) => {
                  setRevision((v) => v + 1);
                  setFeedback({
                    error: !ok,
                    text: ok
                      ? "Đã lưu tên hiển thị."
                      : "Chưa xác nhận thay đổi. Kiểm tra tên hiện tại trước khi thử lại.",
                  });
                });
            }}
          >
            <TextField
              key={`${identity.id}-${identity.version}-${revision}`}
              label="Tên hiển thị" name="displayName" defaultValue={identity.displayName}
              required maxLength={120} autoComplete="nickname" disabled={action.busy}
              error={nameError} hint="Tên này hiển thị khi bạn ghé quán."
              onChange={() => { setNameError(""); setFeedback(null); }}
            />
            <TextField label="Email" readOnly value={identity.email} type="email" />
            <button className="button button--primary" disabled={action.busy}>
              {action.busy ? "Đang lưu…" : "Lưu thay đổi"}
            </button>
            {feedback && <p className="customer-form-feedback" data-error={feedback.error}
              role={feedback.error ? "alert" : "status"}>{feedback.text}</p>}
          </form>
          <Art id="A09-account-still-life" className="customer-profile-art" eager />
        </div>
      </Paper>
    </CustomerAccountLayout>
  );
}
export function AccountPage() {
  return (
    <Frame page={9}>
      <div className="cozy-v2-account-title">
        <Art id="A09-stretch-cat" eager />
        <Title text="Góc nhỏ của bạn" art="S08-flower-divider" />
      </div>
      <CustomerGate>
        <Profile />
      </CustomerGate>
    </Frame>
  );
}
