//! Lock-In Pro (1.4.0): open Stripe Checkout and the customer portal in the
//! default browser. Payment never happens inside Lock-In's webview. The
//! callables createCheckoutSession and createPortalSession hand the webview a
//! URL; this opens it only if it is one of Stripe's two hosted pages (or one of
//! the two legal pages the paywall and Settings link to), so the command can't
//! be used to launch anything else.

use tauri::Url;

/// Stripe's hosted Checkout and its customer portal. Nothing else.
const ALLOWED_HOSTS: [&str; 2] = ["checkout.stripe.com", "billing.stripe.com"];

/// The Terms and Privacy pages on lockinme.com: exactly these two paths.
const LEGAL_HOST: &str = "lockinme.com";
const LEGAL_PATHS: [&str; 2] = ["/terms", "/privacy"];

/// The URL to hand to Windows, or None when it isn't a plain https link to
/// one of Stripe's hosted pages or one of the two legal pages (no user info,
/// no odd port; the legal pages also take no query or fragment).
pub(crate) fn billing_target(url: &str) -> Option<String> {
    let parsed = Url::parse(url).ok()?;
    let plain = parsed.scheme() == "https"
        && parsed.username().is_empty()
        && parsed.password().is_none()
        && parsed.port().is_none();
    let stripe = parsed.host_str().is_some_and(|h| ALLOWED_HOSTS.contains(&h));
    let legal = parsed.host_str() == Some(LEGAL_HOST)
        && LEGAL_PATHS.contains(&parsed.path())
        && parsed.query().is_none()
        && parsed.fragment().is_none();
    (plain && (stripe || legal)).then(|| parsed.to_string())
}

#[tauri::command]
pub fn open_billing_url(url: String) -> Result<(), String> {
    let target = billing_target(&url).ok_or_else(|| "Not a Stripe checkout or portal link, or a legal page".to_string())?;
    use windows::core::{w, HSTRING, PCWSTR};
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;
    // SAFETY: the strings outlive the call; ShellExecuteW only reads them.
    let code = unsafe { ShellExecuteW(None, w!("open"), &HSTRING::from(target.as_str()), PCWSTR::null(), PCWSTR::null(), SW_SHOWNORMAL) };
    if super::shell_execute_succeeded(code.0 as isize) {
        Ok(())
    } else {
        Err(format!("Windows couldn't open the browser (code {})", code.0 as isize))
    }
}

#[cfg(test)]
mod tests {
    use super::billing_target;

    #[test]
    fn stripe_checkout_and_portal_open() {
        assert!(billing_target("https://checkout.stripe.com/c/pay/cs_test_a1#fid").is_some());
        assert!(billing_target("https://billing.stripe.com/p/session/test_YWNj").is_some());
    }

    #[test]
    fn terms_and_privacy_open() {
        assert_eq!(billing_target("https://lockinme.com/terms").as_deref(), Some("https://lockinme.com/terms"));
        assert_eq!(billing_target("https://lockinme.com/privacy").as_deref(), Some("https://lockinme.com/privacy"));
    }

    #[test]
    fn anything_else_is_refused() {
        for bad in [
            "http://checkout.stripe.com/c/pay/x",
            "https://checkout.stripe.com.evil.example/c/pay/x",
            "https://evil.example/?next=https://checkout.stripe.com",
            "https://user@checkout.stripe.com/c/pay/x",
            "https://checkout.stripe.com:8443/c/pay/x",
            "https://stripe.com/",
            "https://dashboard.stripe.com/",
            "file:///C:/Windows/System32/calc.exe",
            "ms-settings:privacy",
            "javascript:alert(1)",
            "",
            "checkout.stripe.com/c/pay/x",
            "http://lockinme.com/terms",
            "https://lockinme.com/",
            "https://lockinme.com/download",
            "https://lockinme.com/terms/../download",
            "https://lockinme.com/terms?next=https://evil.example",
            "https://lockinme.com/privacy#x",
            "https://lockinme.com.evil.example/terms",
            "https://evil.lockinme.com/terms",
            "https://user@lockinme.com/terms",
            "https://lockinme.com:8443/privacy",
        ] {
            assert!(billing_target(bad).is_none(), "{bad} must be refused");
        }
    }
}
