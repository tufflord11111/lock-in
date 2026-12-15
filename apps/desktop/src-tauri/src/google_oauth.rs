//! Sign in with Google (1.4.0): the OAuth 2.0 "installed app" loopback flow.
//!
//! The webview builds the request (client id, PKCE challenge, state); this
//! side does the two things a webview can't:
//!   1. listens on 127.0.0.1 on a port Windows picks (`google_oauth_listen`);
//!   2. opens Google's consent page in the SYSTEM browser, never in the
//!      webview, and waits for the one redirect back (`google_oauth_wait`).
//! It hands back only the authorization code. The code is exchanged (with the
//! PKCE verifier, which never leaves the webview) by the webview itself.
//! docs/GOOGLE_SIGNIN.md has the Google Cloud setup.

use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use tauri::{State, Url};

/// How long the browser has to come back before we give up.
const WAIT: Duration = Duration::from_secs(5 * 60);
/// Google's authorization endpoint, the only page this opens.
const AUTH_ENDPOINT: &str = "https://accounts.google.com/o/oauth2/v2/auth";

#[derive(Default)]
pub struct GoogleOAuthState {
    listener: Mutex<Option<TcpListener>>,
}

#[derive(Debug, PartialEq)]
pub(crate) enum Redirect {
    Code { code: String, state: String },
    Denied { error: String, state: String },
    /// Anything else the browser asks for (favicon.ico): answer and keep waiting.
    Other,
}

/// Reads the request line `GET /?code=…&state=… HTTP/1.1`.
pub(crate) fn parse_redirect(request_line: &str) -> Redirect {
    let mut parts = request_line.split_whitespace();
    let (Some("GET"), Some(target)) = (parts.next(), parts.next()) else { return Redirect::Other };
    let Ok(url) = Url::parse(&format!("http://127.0.0.1{target}")) else { return Redirect::Other };
    if url.path() != "/" {
        return Redirect::Other;
    }
    let get = |k: &str| url.query_pairs().find(|(name, _)| name == k).map(|(_, v)| v.into_owned());
    if let Some(error) = get("error") {
        return Redirect::Denied { error, state: get("state").unwrap_or_default() };
    }
    match (get("code"), get("state")) {
        (Some(code), Some(state)) if !code.is_empty() => Redirect::Code { code, state },
        _ => Redirect::Other,
    }
}

/// The consent URL is opened only if it is Google's endpoint and redirects to
/// this listener's port, so the command can't open anything else.
pub(crate) fn auth_url_allowed(auth_url: &str, port: u16) -> bool {
    let Ok(url) = Url::parse(auth_url) else { return false };
    let endpoint_ok = url.scheme() == "https"
        && url.host_str() == Some("accounts.google.com")
        && url.path() == "/o/oauth2/v2/auth"
        && url.port().is_none()
        && url.username().is_empty();
    let redirect = url.query_pairs().find(|(k, _)| k == "redirect_uri").map(|(_, v)| v.into_owned());
    endpoint_ok && redirect.as_deref() == Some(format!("http://127.0.0.1:{port}").as_str()) && auth_url.starts_with(AUTH_ENDPOINT)
}

const DONE_PAGE: &str = "<!doctype html><meta charset=utf-8><title>Lock-In</title>\
<body style=\"font-family:system-ui;text-align:center;padding:64px\"><h2>You're signed in to Lock-In.</h2>\
<p>You can close this tab and go back to the app.</p></body>";
const FAILED_PAGE: &str = "<!doctype html><meta charset=utf-8><title>Lock-In</title>\
<body style=\"font-family:system-ui;text-align:center;padding:64px\"><h2>Sign-in didn't finish.</h2>\
<p>Close this tab and try again in Lock-In.</p></body>";

fn respond(stream: &mut TcpStream, status: &str, body: &str) {
    let _ = write!(
        stream,
        "HTTP/1.1 {status}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: {}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n{body}",
        body.len()
    );
    let _ = stream.flush();
}

fn first_line(stream: &mut TcpStream) -> Option<String> {
    stream.set_read_timeout(Some(Duration::from_secs(5))).ok()?;
    let mut buf = [0u8; 8192];
    let mut got = Vec::new();
    while !got.windows(2).any(|w| w == b"\r\n") && got.len() < buf.len() {
        let n = stream.read(&mut buf).ok()?;
        if n == 0 {
            break;
        }
        got.extend_from_slice(&buf[..n]);
    }
    let text = String::from_utf8_lossy(&got);
    text.lines().next().map(str::to_string)
}

/// Waits for the redirect that carries `expected_state`, answering every
/// request with a small page. Returns the code, or why there isn't one.
pub(crate) fn wait_for_code(listener: TcpListener, expected_state: &str, wait: Duration) -> Result<String, String> {
    listener.set_nonblocking(true).map_err(|e| e.to_string())?;
    let deadline = Instant::now() + wait;
    loop {
        if Instant::now() >= deadline {
            return Err("timeout".into());
        }
        match listener.accept() {
            Ok((mut stream, _)) => {
                let _ = stream.set_nonblocking(false);
                let line = first_line(&mut stream).unwrap_or_default();
                match parse_redirect(&line) {
                    Redirect::Code { code, state } if state == expected_state => {
                        respond(&mut stream, "200 OK", DONE_PAGE);
                        return Ok(code);
                    }
                    Redirect::Denied { error, state } if state == expected_state => {
                        respond(&mut stream, "200 OK", FAILED_PAGE);
                        return Err(if error == "access_denied" { "cancelled".into() } else { error });
                    }
                    Redirect::Code { .. } | Redirect::Denied { .. } => {
                        // Not about the request we sent: ignore it and keep waiting.
                        respond(&mut stream, "400 Bad Request", FAILED_PAGE);
                    }
                    Redirect::Other => respond(&mut stream, "404 Not Found", ""),
                }
            }
            Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => std::thread::sleep(Duration::from_millis(100)),
            Err(e) => return Err(e.to_string()),
        }
    }
}

/// Opens a listener on the loopback address only, on a port Windows picks.
#[tauri::command]
pub fn google_oauth_listen(state: State<GoogleOAuthState>) -> Result<u16, String> {
    let listener = TcpListener::bind(("127.0.0.1", 0)).map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    *state.listener.lock().map_err(|e| e.to_string())? = Some(listener);
    Ok(port)
}

/// Opens Google's consent page in the system browser and waits for the code.
#[tauri::command]
pub async fn google_oauth_wait(auth_url: String, expected_state: String, state: State<'_, GoogleOAuthState>) -> Result<String, String> {
    let listener = state.listener.lock().map_err(|e| e.to_string())?.take().ok_or("not listening")?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    if !auth_url_allowed(&auth_url, port) || expected_state.len() < 16 {
        return Err("refused".into());
    }
    open_in_system_browser(&auth_url)?;
    tauri::async_runtime::spawn_blocking(move || wait_for_code(listener, &expected_state, WAIT))
        .await
        .map_err(|e| e.to_string())?
}

/// Drops a listener that was opened but never waited on (the user backed out).
#[tauri::command]
pub fn google_oauth_cancel(state: State<GoogleOAuthState>) {
    if let Ok(mut l) = state.listener.lock() {
        l.take();
    }
}

fn open_in_system_browser(url: &str) -> Result<(), String> {
    use windows::core::{w, HSTRING, PCWSTR};
    use windows::Win32::UI::Shell::ShellExecuteW;
    use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;
    // SAFETY: the strings outlive the call; ShellExecuteW only reads them.
    let code = unsafe { ShellExecuteW(None, w!("open"), &HSTRING::from(url), PCWSTR::null(), PCWSTR::null(), SW_SHOWNORMAL) };
    if super::shell_execute_succeeded(code.0 as isize) {
        Ok(())
    } else {
        Err(format!("Windows couldn't open the browser (code {})", code.0 as isize))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_redirect_carries_code_and_state() {
        assert_eq!(
            parse_redirect("GET /?state=abc&code=4%2F0AQl-xyz&scope=email HTTP/1.1"),
            Redirect::Code { code: "4/0AQl-xyz".into(), state: "abc".into() }
        );
        assert_eq!(
            parse_redirect("GET /?error=access_denied&state=abc HTTP/1.1"),
            Redirect::Denied { error: "access_denied".into(), state: "abc".into() }
        );
        assert_eq!(parse_redirect("GET /favicon.ico HTTP/1.1"), Redirect::Other);
        assert_eq!(parse_redirect("POST /?code=1&state=2 HTTP/1.1"), Redirect::Other);
        assert_eq!(parse_redirect("GET /?code=&state=2 HTTP/1.1"), Redirect::Other);
        assert_eq!(parse_redirect(""), Redirect::Other);
    }

    #[test]
    fn only_googles_consent_page_back_to_this_port_opens() {
        let ok = "https://accounts.google.com/o/oauth2/v2/auth?client_id=x&redirect_uri=http%3A%2F%2F127.0.0.1%3A51234&response_type=code";
        assert!(auth_url_allowed(ok, 51234));
        assert!(!auth_url_allowed(ok, 51235), "another port");
        for bad in [
            "https://accounts.google.com.evil.example/o/oauth2/v2/auth?redirect_uri=http%3A%2F%2F127.0.0.1%3A51234",
            "http://accounts.google.com/o/oauth2/v2/auth?redirect_uri=http%3A%2F%2F127.0.0.1%3A51234",
            "https://accounts.google.com/signin?redirect_uri=http%3A%2F%2F127.0.0.1%3A51234",
            "https://accounts.google.com/o/oauth2/v2/auth?redirect_uri=http%3A%2F%2Fevil.example%3A51234",
            "https://accounts.google.com/o/oauth2/v2/auth?redirect_uri=http%3A%2F%2Flocalhost%3A51234",
            "file:///C:/Windows/System32/calc.exe",
        ] {
            assert!(!auth_url_allowed(bad, 51234), "{bad}");
        }
    }

    fn get(port: u16, path: &str) -> String {
        let mut s = TcpStream::connect(("127.0.0.1", port)).unwrap();
        write!(s, "GET {path} HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n").unwrap();
        let mut out = String::new();
        let _ = s.read_to_string(&mut out);
        out
    }

    #[test]
    fn the_loopback_listener_returns_the_code_for_our_state_only() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        let client = std::thread::spawn(move || {
            let fav = get(port, "/favicon.ico");
            let forged = get(port, "/?code=evil&state=someone-elses");
            let real = get(port, "/?code=the-code&state=ours-ours-ours-16");
            (fav, forged, real)
        });
        let code = wait_for_code(listener, "ours-ours-ours-16", Duration::from_secs(10));
        let (fav, forged, real) = client.join().unwrap();
        assert_eq!(code.unwrap(), "the-code");
        assert!(fav.starts_with("HTTP/1.1 404"));
        assert!(forged.starts_with("HTTP/1.1 400"));
        assert!(real.starts_with("HTTP/1.1 200") && real.contains("signed in to Lock-In"));
    }

    #[test]
    fn a_cancelled_consent_and_a_timeout_end_the_wait() {
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        let client = std::thread::spawn(move || {
            // Someone else's error doesn't end our wait; ours does.
            let stranger = get(port, "/?error=access_denied&state=x");
            let ours = get(port, "/?error=access_denied&state=ours-ours-ours-16");
            (stranger, ours)
        });
        assert_eq!(wait_for_code(listener, "ours-ours-ours-16", Duration::from_secs(10)), Err("cancelled".into()));
        let (stranger, ours) = client.join().unwrap();
        assert!(stranger.starts_with("HTTP/1.1 400"));
        assert!(ours.contains("didn't finish"));

        let idle = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        assert_eq!(wait_for_code(idle, "ours-ours-ours-16", Duration::from_millis(300)), Err("timeout".into()));
    }

    #[test]
    fn it_listens_on_loopback_only() {
        let src = include_str!("google_oauth.rs");
        assert!(src.contains("TcpListener::bind((\"127.0.0.1\", 0))"));
        assert!(!src.contains(concat!("0.0.0", ".0")));
    }
}
