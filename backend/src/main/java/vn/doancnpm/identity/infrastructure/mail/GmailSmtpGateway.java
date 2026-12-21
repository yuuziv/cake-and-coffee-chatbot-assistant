package vn.doancnpm.identity.infrastructure.mail;

import jakarta.mail.*;
import jakarta.mail.internet.*;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import vn.doancnpm.identity.application.*;
import vn.doancnpm.identity.domain.TokenPurpose;

/** Real authenticated SMTP; no HTTP/account-dependent network probe and no transport exception logging. */
public final class GmailSmtpGateway implements IdentityMailGateway {
    private final GmailSmtpSettings settings;
    private final Clock clock;
    private final Function<Properties,Session> sessions;
    private long minute = Long.MIN_VALUE, day = Long.MIN_VALUE;
    private int minuteAttempts, dayAttempts;
    public GmailSmtpGateway(GmailSmtpSettings settings, Clock clock) { this(settings, clock, Session::getInstance); }
    // Test-only seam for a loopback STARTTLS fixture and its private trust root, never environment-bound.
    GmailSmtpGateway(GmailSmtpSettings settings, Clock clock, Function<Properties,Session> sessions) {
        this.settings = settings; this.clock = clock; this.sessions = sessions;
    }
    @Override public boolean available() { return settings.configured(); }
    private synchronized boolean reserveAttempt() {
        long now = clock.instant().getEpochSecond(), currentMinute = Math.floorDiv(now, 60), currentDay = Math.floorDiv(now, 86400);
        if (minute != currentMinute) { minute = currentMinute; minuteAttempts = 0; }
        if (day != currentDay) { day = currentDay; dayAttempts = 0; }
        if (minuteAttempts >= settings.maxPerMinute() || dayAttempts >= settings.maxPerDay()) return false;
        minuteAttempts++; dayAttempts++; return true;
    }
    @Override public void send(String recipient, TokenPurpose purpose, String token) {
        if (!available() || purpose == null || token == null || !token.matches("[A-Za-z0-9_-]{43}")) throw unavailable();
        boolean verification=purpose==TokenPurpose.EMAIL_VERIFICATION;
        String link=settings.publicOrigin().replaceFirst("/$", "")+(verification?"/verify-email":"/reset-password")+"#token="+token;
        deliver(recipient,verification?"Xác minh email · Coffee & Cake":"Đặt lại mật khẩu · Coffee & Cake",(verification?"Xác minh email:":"Đặt lại mật khẩu:")+"\n\n"+link+"\nLiên kết chỉ dùng một lần và sẽ hết hạn.");
    }
    @Override public void sendOwner(String recipient,IdentityMailGateway.OwnerPurpose purpose,String code){
        if(purpose==null||code==null||purpose!=IdentityMailGateway.OwnerPurpose.SECURITY_NOTICE&&!code.matches("[A-Za-z0-9_-]{22}"))throw unavailable();
        String text=purpose==IdentityMailGateway.OwnerPurpose.SECURITY_NOTICE?"Email bảo mật Owner vừa được thay đổi. Nếu không phải bạn, hãy dùng quy trình khôi phục độc lập đã được phê duyệt.":"Mã xác minh Owner ("+purpose.name()+"): "+code+"\nMã có hiệu lực 5 phút và chỉ dùng một lần. Không chia sẻ mã.";
        deliver(recipient,"Bảo mật Owner · Coffee & Cake",text);
    }
    private void deliver(String recipient,String subject,String text){
        if(!available())throw unavailable();
        String to;
        try { to = GmailSmtpSettings.mailbox(recipient); } catch (IllegalArgumentException invalid) { throw unavailable(); }
        if (!reserveAttempt()) throw unavailable();
        var props = new Properties();
        props.setProperty("mail.smtp.auth", "true");
        props.setProperty("mail.smtp.auth.mechanisms", "LOGIN");
        props.setProperty("mail.smtp.starttls.enable", "true");
        props.setProperty("mail.smtp.starttls.required", "true");
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3");
        props.setProperty("mail.smtp.connectiontimeout", Integer.toString(settings.connectionTimeoutMs()));
        props.setProperty("mail.smtp.timeout", Integer.toString(settings.readTimeoutMs()));
        props.setProperty("mail.smtp.writetimeout", Integer.toString(settings.writeTimeoutMs()));
        props.setProperty("mail.smtp.from", GmailSmtpSettings.mailbox(settings.from()));
        props.setProperty("mail.smtp.quitwait", "false");
        props.setProperty("mail.smtp.sendpartial", "false");
        props.setProperty("mail.debug", "false");
        props.setProperty("mail.debug.auth", "false");
        props.setProperty("mail.debug.auth.username", "false");
        props.setProperty("mail.debug.auth.password", "false");
        Transport transport = null;
        try {
            var session=sessions.apply(props);session.setDebug(false);
            var message=new MimeMessage(session);
            message.setFrom(new InternetAddress(settings.from(),true));
            message.setRecipient(Message.RecipientType.TO,new InternetAddress(to,true));
            message.setSubject(subject,"UTF-8");message.setText(text,"UTF-8");
            message.setSentDate(Date.from(clock.instant()));
            message.setHeader("Auto-Submitted", "auto-generated");
            message.saveChanges();
            transport = session.getTransport("smtp");
            transport.connect(settings.host(), settings.port(), settings.username(), settings.password());
            transport.sendMessage(message, message.getAllRecipients());
        } catch (MessagingException | RuntimeException failure) {
            // Server replies/exception causes can echo credentials, recipient or message data.
            throw unavailable();
        } finally {
            // An accepted DATA response is not undone by a failed QUIT; never retry automatically.
            if (transport != null) try { transport.close(); } catch (MessagingException | RuntimeException ignored) { }
        }
    }
    private static IdentityProblem unavailable() { return new IdentityProblem(IdentityProblem.Code.DELIVERY_UNAVAILABLE); }
}
