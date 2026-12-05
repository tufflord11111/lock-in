//! Which process is on the other end of a loopback connection.
//!
//! A heartbeat's headers are whatever the sender typed: `curl -H "Origin:
//! chrome-extension://<Web Guard's id>"` passed every check heartbeat.rs had.
//! Windows knows who owns each TCP connection (GetExtendedTcpTable), so a beat
//! counts only when that process is the browser it claims to come from.
//!
//! Also here: each browser's instances (one top process per user-data-dir) and
//! how many windows each one has, for the per-instance check in coverage.rs.

use crate::browsers;
use crate::heartbeat::Attested;
use std::collections::HashMap;
use std::net::{IpAddr, SocketAddr};
use sysinfo::{Pid, ProcessRefreshKind, System, UpdateKind};

/// The PID owning the client end of an IPv4 loopback connection to `server`.
pub fn owning_pid(client: SocketAddr, server: SocketAddr) -> Option<u32> {
    use windows::Win32::NetworkManagement::IpHelper::{
        GetExtendedTcpTable, MIB_TCPROW_OWNER_PID, MIB_TCPTABLE_OWNER_PID, TCP_TABLE_OWNER_PID_ALL,
    };
    use windows::Win32::Networking::WinSock::AF_INET;
    let (IpAddr::V4(cip), IpAddr::V4(sip)) = (client.ip(), server.ip()) else {
        return None;
    };
    let mut size = 0u32;
    unsafe {
        let _ = GetExtendedTcpTable(None, &mut size, false, AF_INET.0 as u32, TCP_TABLE_OWNER_PID_ALL, 0);
    }
    if size == 0 {
        return None;
    }
    // Rows are u32s, so a u32 buffer keeps them aligned.
    let mut buf = vec![0u32; (size as usize).div_ceil(4) + 16];
    let mut len = (buf.len() * 4) as u32;
    let rc = unsafe {
        GetExtendedTcpTable(Some(buf.as_mut_ptr().cast()), &mut len, false, AF_INET.0 as u32, TCP_TABLE_OWNER_PID_ALL, 0)
    };
    if rc != 0 {
        return None;
    }
    let table = unsafe { &*(buf.as_ptr() as *const MIB_TCPTABLE_OWNER_PID) };
    let rows: &[MIB_TCPROW_OWNER_PID] =
        unsafe { std::slice::from_raw_parts(table.table.as_ptr(), table.dwNumEntries as usize) };
    // Addresses are in network byte order; ports in the low 16 bits, also network order.
    let port = |p: u32| u16::from_be((p & 0xffff) as u16);
    let addr = |a: u32| std::net::Ipv4Addr::from(u32::from_be(a));
    rows.iter()
        .find(|r| {
            port(r.dwLocalPort) == client.port()
                && addr(r.dwLocalAddr) == cip
                && port(r.dwRemotePort) == server.port()
                && addr(r.dwRemoteAddr) == sip
        })
        .map(|r| r.dwOwningPid)
}

/// The browser id of a process, from its own name and path.
fn browser_of(sys: &System, pid: u32) -> Option<&'static str> {
    let p = sys.process(Pid::from_u32(pid))?;
    let name = p.name().to_lowercase();
    let stem = name.strip_suffix(".exe").unwrap_or(&name).to_string();
    let path = p.exe().map(|e| e.to_string_lossy().to_lowercase());
    browsers::identify(&stem, path.as_deref())
}

/// Climb from `pid` while the parent is the same browser. The top one is the
/// browser process of that instance: Chromium starts one per user-data-dir,
/// and every renderer, GPU and network process sits under it.
pub fn root_of(pid: u32, parent_of: &dyn Fn(u32) -> Option<u32>, browser_of: &dyn Fn(u32) -> Option<&'static str>) -> u32 {
    let Some(brand) = browser_of(pid) else { return pid };
    let mut at = pid;
    // A parent loop can't happen on Windows, but a reused PID could fake one.
    for _ in 0..16 {
        match parent_of(at) {
            Some(parent) if parent != at && browser_of(parent) == Some(brand) => at = parent,
            _ => break,
        }
    }
    at
}

fn refreshed() -> System {
    let mut sys = System::new();
    sys.refresh_processes_specifics(ProcessRefreshKind::new().with_exe(UpdateKind::OnlyIfNotSet).with_cmd(UpdateKind::OnlyIfNotSet));
    sys
}

/// A Chromium child process: renderer, GPU, utility, crashpad handler. Chrome
/// starts each with exactly one `--type=<kind>`; the browser process never has
/// one. Being called a helper hides a process tree from lockdown, so only that
/// exact shape counts. Anything Chromium could read as a browser is not a
/// helper: a `--type=` after the `--` terminator (an argument, not a switch),
/// an empty value, or a second type switch in any spelling (`-type`, `/type`,
/// `--TYPE`), since the last one wins. An empty command line (Windows wouldn't
/// let it be read) says nothing.
pub fn is_helper(cmd: &[String]) -> bool {
    let mut kinds = Vec::new();
    for a in cmd.iter().skip(1) {
        if a == "--" {
            break;
        }
        let Some(body) = a.strip_prefix("--").or_else(|| a.strip_prefix('-')).or_else(|| a.strip_prefix('/')) else {
            continue;
        };
        let key = body.split_once('=').map_or(body, |(k, _)| k);
        if key.eq_ignore_ascii_case("type") {
            kinds.push(a.as_str());
        }
    }
    matches!(kinds.as_slice(), [only] if only.strip_prefix("--type=").is_some_and(|v| !v.is_empty()))
}

/// Who owns this loopback connection, if it is a known browser.
pub fn who(client: SocketAddr, server: SocketAddr) -> Option<Attested> {
    let pid = owning_pid(client, server)?;
    let sys = refreshed();
    let browser = browser_of(&sys, pid)?;
    let parent_of = |p: u32| sys.process(Pid::from_u32(p)).and_then(|x| x.parent()).map(|x| x.as_u32());
    let brand_of = |p: u32| browser_of(&sys, p);
    Some(Attested { browser, root: root_of(pid, &parent_of, &brand_of) })
}

/// The instances (top processes) of each running browser, from a process list
/// already refreshed with exe paths and command lines. `visible` holds the
/// processes with a visible top-level window: a helper never owns one (the
/// browser process does), so a process that does is never taken for a helper,
/// whatever its command line says.
pub fn instances(sys: &System, visible: &std::collections::HashSet<u32>) -> HashMap<&'static str, Vec<u32>> {
    let parent_of = |p: u32| sys.process(Pid::from_u32(p)).and_then(|x| x.parent()).map(|x| x.as_u32());
    let brand_of = |p: u32| browser_of(sys, p);
    let helper = |p: u32| !visible.contains(&p) && sys.process(Pid::from_u32(p)).is_some_and(|x| is_helper(x.cmd()));
    let pids: Vec<u32> = sys.processes().keys().map(|p| p.as_u32()).collect();
    instances_from(&pids, &parent_of, &brand_of, &helper)
}

/// The tops of each browser's process trees. A helper (--type=) is never one,
/// even when its parent is gone: a crashpad handler or renderer left behind
/// by a browser process that exited isn't a browser anyone can use, and as
/// its own "instance" it had no check-in and closed the whole browser.
pub fn instances_from(
    pids: &[u32],
    parent_of: &dyn Fn(u32) -> Option<u32>,
    brand_of: &dyn Fn(u32) -> Option<&'static str>,
    helper: &dyn Fn(u32) -> bool,
) -> HashMap<&'static str, Vec<u32>> {
    let mut out: HashMap<&'static str, Vec<u32>> = HashMap::new();
    for &pid in pids {
        if let Some(brand) = brand_of(pid) {
            if root_of(pid, parent_of, brand_of) == pid && !helper(pid) {
                out.entry(brand).or_default().push(pid);
            }
        }
    }
    out
}

/// What Lock-In knows about one top-level window, read from Windows.
#[derive(Debug, Clone, PartialEq)]
pub struct WindowFacts {
    pub visible: bool,
    pub title_len: i32,
    /// Has an owner window: bubbles, menus, dialogs, extension popups.
    pub owned: bool,
    pub style: u32,
    pub ex_style: u32,
    /// DWM cloaked: on another virtual desktop, or hidden by the shell.
    pub cloaked: bool,
    pub class: String,
}

/// Window styles (winuser.h).
pub const WS_POPUP: u32 = 0x8000_0000;
pub const WS_CAPTION: u32 = 0x00C0_0000;
pub const WS_EX_TOOLWINDOW: u32 = 0x0000_0080;
pub const WS_EX_TOPMOST: u32 = 0x0000_0008;
pub const WS_EX_DLGMODALFRAME: u32 = 0x0000_0001;

/// Does this window count as one browser window, the way Web Guard counts?
///
/// Web Guard counts chrome.windows.getAll({windowTypes: ["normal", "popup",
/// "app", "devtools"]}) in its profile (plus Incognito when it's allowed
/// there): tabbed windows, window.open popups, installed web apps (PWAs) and
/// undocked DevTools, minimized or not. Each of those is a Chromium frame
/// window here: class Chrome_WidgetWin_1, unowned, titled, a captioned frame
/// (fullscreen drops the caption but isn't a popup). Everything else Chromium
/// draws is a WS_POPUP widget with no caption and/or an owner or always on
/// top: extension popups, the downloads and Cast bubbles, menus, the omnibox
/// list, picture in picture, the tab being dragged. System dialogs (print,
/// Save as) are class #32770. Chrome's Task Manager (Shift+Esc) is a captioned
/// frame like a browser window, but a dialog frame: WS_EX_DLGMODALFRAME, which
/// no window Web Guard counts has (measured: fixtures/chrome-windows-2026-12.json).
/// None of those count, so none can push this
/// count above a covered browser's check-ins. Leaving a real window out can
/// only miss a window, never close a covered browser.
///
/// The profile picker and a Guest window are browser frames like any other,
/// and they count: Web Guard can't see either, so the browser closes. The
/// picker is not left out on purpose. Its only trait, the AppUserModelID
/// "Chrome.UserData.SystemProfile", can be copied by windows a page is open
/// in (a profile folder named "SystemProfile", an --app window whose URL
/// ends in ".SystemProfile"; measured, fixtures/chrome-windows-2026-12.json).
pub fn counts_as_browser_window(w: &WindowFacts) -> bool {
    w.visible
        && w.title_len > 0
        && !w.owned
        && !w.cloaked
        && w.class == "Chrome_WidgetWin_1"
        && w.ex_style & (WS_EX_TOOLWINDOW | WS_EX_TOPMOST | WS_EX_DLGMODALFRAME) == 0
        // A popup widget without a caption is a bubble, menu or overlay.
        && !(w.style & WS_POPUP != 0 && w.style & WS_CAPTION == 0)
}

/// Every top-level window with its owning process, read from Windows.
fn top_level_windows() -> Vec<(u32, WindowFacts)> {
    top_level_windows_with_handles().into_iter().map(|(pid, _, w)| (pid, w)).collect()
}

/// top_level_windows, with each window's handle.
fn top_level_windows_with_handles() -> Vec<(u32, isize, WindowFacts)> {
    use windows::core::BOOL;
    use windows::Win32::Foundation::{HWND, LPARAM};
    use windows::Win32::Graphics::Dwm::{DwmGetWindowAttribute, DWMWA_CLOAKED};
    use windows::Win32::UI::WindowsAndMessaging::{
        EnumWindows, GetClassNameW, GetWindow, GetWindowLongW, GetWindowTextLengthW, GetWindowThreadProcessId,
        IsWindowVisible, GWL_EXSTYLE, GWL_STYLE, GW_OWNER,
    };
    unsafe extern "system" fn add(hwnd: HWND, lparam: LPARAM) -> BOOL {
        let out = unsafe { &mut *(lparam.0 as *mut Vec<(u32, isize, WindowFacts)>) };
        unsafe {
            let mut cloaked = 0u32;
            let _ = DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED, (&mut cloaked as *mut u32).cast(), 4);
            let mut class = [0u16; 64];
            let n = GetClassNameW(hwnd, &mut class) as usize;
            let mut pid = 0u32;
            GetWindowThreadProcessId(hwnd, Some(&mut pid));
            out.push((
                pid,
                hwnd.0 as isize,
                WindowFacts {
                    visible: IsWindowVisible(hwnd).as_bool(),
                    title_len: GetWindowTextLengthW(hwnd),
                    owned: GetWindow(hwnd, GW_OWNER).is_ok_and(|o| !o.is_invalid()),
                    style: GetWindowLongW(hwnd, GWL_STYLE) as u32,
                    ex_style: GetWindowLongW(hwnd, GWL_EXSTYLE) as u32,
                    cloaked: cloaked != 0,
                    class: String::from_utf16_lossy(&class[..n]),
                },
            ));
        }
        BOOL(1)
    }
    let mut out = Vec::new();
    unsafe {
        let _ = EnumWindows(Some(add), LPARAM(&mut out as *mut Vec<(u32, isize, WindowFacts)> as isize));
    }
    out
}

/// A window's AppUserModelID, if it has one. For the diagnostic only: no
/// count depends on it.
#[cfg(test)]
fn app_user_model_id(hwnd: isize) -> Option<String> {
    use windows::core::GUID;
    use windows::Win32::Foundation::{HWND, PROPERTYKEY};
    use windows::Win32::System::Com::StructuredStorage::PropVariantToString;
    use windows::Win32::UI::Shell::PropertiesSystem::{IPropertyStore, SHGetPropertyStoreForWindow};
    const PKEY_APP_USER_MODEL_ID: PROPERTYKEY =
        PROPERTYKEY { fmtid: GUID::from_u128(0x9f4c2855_9f79_4b39_a8d0_e1d42de1d5f3), pid: 5 };
    unsafe {
        let store = SHGetPropertyStoreForWindow::<IPropertyStore>(HWND(hwnd as *mut _)).ok()?;
        let value = store.GetValue(&PKEY_APP_USER_MODEL_ID).ok()?;
        let mut buf = [0u16; 256];
        PropVariantToString(&value, &mut buf).ok()?;
        let len = buf.iter().position(|&c| c == 0).unwrap_or(buf.len());
        Some(String::from_utf16_lossy(&buf[..len])).filter(|id| !id.is_empty())
    }
}

/// Browser windows per process (counts_as_browser_window).
pub fn chromium_windows_by_pid() -> HashMap<u32, u32> {
    let mut counts = HashMap::new();
    for (pid, w) in top_level_windows() {
        if counts_as_browser_window(&w) {
            *counts.entry(pid).or_default() += 1;
        }
    }
    counts
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_root_is_the_top_process_of_the_same_browser() {
        // explorer(1) -> chrome(10) -> chrome(11, network) ; chrome(20, --user-data-dir) -> chrome(21)
        let parent = |p: u32| match p {
            10 => Some(1),
            11 => Some(10),
            20 => Some(1),
            21 => Some(20),
            30 => Some(10), // an editor Chrome started: not Chrome's
            _ => None,
        };
        let brand = |p: u32| match p {
            10 | 11 | 20 | 21 => Some("chrome"),
            _ => None,
        };
        assert_eq!(root_of(11, &parent, &brand), 10);
        assert_eq!(root_of(10, &parent, &brand), 10);
        assert_eq!(root_of(21, &parent, &brand), 20, "a second user-data-dir is its own instance");
        assert_eq!(root_of(30, &parent, &brand), 30);
    }

    #[test]
    fn a_helper_process_is_never_an_instance_even_with_its_parent_gone() {
        // chrome(10) browser -> chrome(11, renderer); chrome(30, crashpad handler)
        // whose browser process exited; chrome(40) whose command line couldn't be read.
        let parent = |p: u32| match p {
            11 => Some(10),
            30 => Some(999), // gone
            _ => Some(1),
        };
        let brand = |p: u32| matches!(p, 10 | 11 | 30 | 40).then_some("chrome");
        let cmds: HashMap<u32, Vec<String>> = HashMap::from([
            (10, vec!["chrome.exe".into()]),
            (11, vec!["chrome.exe".into(), "--type=renderer".into()]),
            (30, vec!["chrome.exe".into(), "--type=crashpad-handler".into(), "--monitor-self".into()]),
            (40, vec![]),
        ]);
        let helper = |p: u32| cmds.get(&p).is_some_and(|c| is_helper(c));
        let mut got = instances_from(&[10, 11, 30, 40], &parent, &brand, &helper).remove("chrome").unwrap();
        got.sort();
        assert_eq!(got, vec![10, 40], "the orphaned crashpad handler isn't an instance; an unreadable one still is");
        assert!(!is_helper(&["chrome.exe".into(), "--profile-directory=Profile 2".into()]));
        assert!(!is_helper(&["--type=renderer".into()]), "the exe path itself isn't a flag");
    }

    #[test]
    fn only_a_command_line_chromium_reads_as_a_child_is_a_helper() {
        // Review finding: `chrome.exe --user-data-dir=b -- --type=x` is a normal
        // browser (after "--" nothing is a switch) but was called a helper, which
        // hid that whole copy beside a covered one.
        let cmd = |args: &[&str]| -> Vec<String> { std::iter::once("chrome.exe").chain(args.iter().copied()).map(String::from).collect() };
        for real_child in [
            &["--type=renderer", "--lang=en-US"][..],
            &["--type=crashpad-handler", "--monitor-self"],
            &["--user-data-dir=other-folder", "--type=gpu-process"],
        ] {
            assert!(is_helper(&cmd(real_child)), "{real_child:?}");
        }
        for browser in [
            &["--user-data-dir=other-folder", "--", "--type=x"][..],
            &["--type="],
            &["--type=renderer", "--type="],
            &["--type=renderer", "-type="],
            &["--type=renderer", "/type=gpu-process"],
            &["--type=renderer", "--TYPE=x"],
            &["-type=renderer"],
            &["/type=renderer"],
            &["--type"],
            &["--", "--type=renderer"],
            &["https://example.com/?--type=renderer"],
        ] {
            assert!(!is_helper(&cmd(browser)), "{browser:?} is a browser to Chromium, so it must stay an instance");
        }
    }

    #[test]
    fn a_process_with_a_window_is_an_instance_whatever_its_command_line() {
        // B's main process claims to be a child; it owns a window, so it isn't one.
        let parent = |p: u32| match p {
            11 => Some(10),
            21 => Some(20),
            _ => Some(1),
        };
        let brand = |p: u32| matches!(p, 10 | 11 | 20 | 21).then_some("chrome");
        let looks_like_child = |p: u32| p == 20 || p == 11 || p == 21;
        let visible = std::collections::HashSet::from([10u32, 20]);
        let helper = |p: u32| !visible.contains(&p) && looks_like_child(p);
        let mut got = instances_from(&[10, 11, 20, 21], &parent, &brand, &helper).remove("chrome").unwrap();
        got.sort();
        assert_eq!(got, vec![10, 20]);
        // Without a window it's still a helper (the orphaned crashpad handler case).
        let none: std::collections::HashSet<u32> = std::collections::HashSet::new();
        let helper = |p: u32| !none.contains(&p) && looks_like_child(p);
        assert_eq!(instances_from(&[10, 11, 20, 21], &parent, &brand, &helper).remove("chrome").unwrap(), vec![10]);
    }

    #[test]
    fn a_connection_from_this_test_is_owned_by_this_test_not_a_browser() {
        use std::net::{TcpListener, TcpStream};
        let listener = TcpListener::bind(("127.0.0.1", 0)).unwrap();
        let server = listener.local_addr().unwrap();
        let client = TcpStream::connect(server).unwrap();
        let (_accepted, peer) = listener.accept().unwrap();
        assert_eq!(peer, client.local_addr().unwrap());
        assert_eq!(owning_pid(peer, server), Some(std::process::id()));
        assert_eq!(who(peer, server), None, "the test runner isn't a browser");
    }

    // Styles below follow Chromium's HWNDMessageHandler: a browser frame is
    // WS_OVERLAPPEDWINDOW-like (caption + thick frame + system menu), a widget
    // that isn't a frame is WS_POPUP with no caption. Only the laptop proves
    // the live values (docs/1.3.1/LAPTOP_CHECKLIST.md).
    const FRAME: u32 = 0x00CF_0000 | 0x1000_0000; // WS_OVERLAPPEDWINDOW | WS_VISIBLE
    const MINIMIZED: u32 = FRAME | 0x2000_0000; // + WS_MINIMIZE
    const FULLSCREEN: u32 = 0x1000_0000; // caption and thick frame removed, not a popup
    const POPUP: u32 = WS_POPUP | 0x1000_0000;

    fn win(title: &str, style: u32, ex: u32, owned: bool, class: &str) -> WindowFacts {
        WindowFacts { visible: true, title_len: title.len() as i32, owned, style, ex_style: ex, cloaked: false, class: class.into() }
    }
    const CW: &str = "Chrome_WidgetWin_1";

    #[test]
    fn windows_web_guard_counts_are_counted_here_too() {
        // getAll's normal, popup, app and devtools windows: all Chromium frames.
        for (what, w) in [
            ("tabbed window", win("YouTube - Google Chrome", FRAME, 0, false, CW)),
            ("minimized window", win("Docs - Google Chrome", MINIMIZED, 0, false, CW)),
            ("fullscreen window", win("Video - Google Chrome", FULLSCREEN, 0, false, CW)),
            ("window.open popup", win("Sign in", FRAME, 0, false, CW)),
            ("installed web app (PWA), Chrome or Edge", win("Spotify", FRAME, 0, false, CW)),
            ("undocked DevTools", win("DevTools - example.com", FRAME, 0, false, CW)),
        ] {
            assert!(counts_as_browser_window(&w), "{what}");
        }
    }

    #[test]
    fn nothing_web_guard_leaves_out_is_counted_here() {
        for (what, w) in [
            ("extension popup (owned bubble)", win("Lock-In Web Guard", POPUP, 0, true, CW)),
            ("downloads bubble", win("Downloads", POPUP, 0, true, CW)),
            ("Cast dialog (bubble)", win("Cast", POPUP, 0, true, CW)),
            ("picture in picture", win("Picture in picture", POPUP, WS_EX_TOPMOST, false, CW)),
            ("document picture in picture", win("Meet", FRAME, WS_EX_TOPMOST, false, CW)),
            ("tab being dragged", win("New Tab", POPUP, WS_EX_TOPMOST | WS_EX_TOOLWINDOW, false, CW)),
            ("unowned popup widget, no caption (menu, overlay)", win("menu", POPUP, 0, false, CW)),
            ("system print dialog", win("Print", POPUP | WS_CAPTION, 0, true, "#32770")),
            ("Save as dialog", win("Save As", POPUP | WS_CAPTION, 0, true, "#32770")),
            ("Chrome's Task Manager (dialog frame)", win("Task Manager - Google Chrome", FRAME, WS_EX_DLGMODALFRAME, false, CW)),
            ("Edge sidebar as a tool window", win("Copilot", FRAME, WS_EX_TOOLWINDOW, false, CW)),
            ("hidden window (startup boost)", WindowFacts { visible: false, ..win("Edge", FRAME, 0, false, CW) }),
            ("untitled helper", win("", FRAME, 0, false, CW)),
            ("another virtual desktop", WindowFacts { cloaked: true, ..win("Chrome", FRAME, 0, false, CW) }),
            ("not a Chromium window", win("Notepad", FRAME, 0, false, "Notepad")),
        ] {
            assert!(!counts_as_browser_window(&w), "{what}");
        }
    }

    /// Windows measured on a real PC (fixtures/chrome-windows-2026-12.json):
    /// counted here exactly when Web Guard counts them.
    #[test]
    fn measured_chrome_windows_are_counted_exactly_when_web_guard_counts_them() {
        let json: serde_json::Value =
            serde_json::from_str(include_str!("../fixtures/chrome-windows-2026-12.json")).unwrap();
        let hex = |v: &serde_json::Value| u32::from_str_radix(v.as_str().unwrap().trim_start_matches("0x"), 16).unwrap();
        let windows = json["windows"].as_array().unwrap();
        assert_eq!(windows.len(), 11);
        for w in windows {
            let facts = WindowFacts {
                visible: true,
                title_len: 1,
                owned: false,
                style: hex(&w["style"]),
                ex_style: hex(&w["ex_style"]),
                cloaked: false,
                class: w["class"].as_str().unwrap().into(),
            };
            assert_eq!(counts_as_browser_window(&facts), w["lock_in_counts"].as_bool().unwrap(), "{}", w["kind"]);
            // Lock-In counts every window Web Guard counts; a window it counts
            // beyond those is one Web Guard can't see (Guest, the picker), and closes.
            if w["web_guard_counts"].as_bool().unwrap() {
                assert!(counts_as_browser_window(&facts), "{}", w["kind"]);
            }
        }
    }

    /// Security check on fcad886: leaving out windows whose AppUserModelID
    /// ended in ".SystemProfile" left out windows a page was open in. The
    /// picker and every measured window with its ID now count.
    #[test]
    fn the_profile_picker_and_windows_with_its_id_all_count() {
        let json: serde_json::Value =
            serde_json::from_str(include_str!("../fixtures/chrome-windows-2026-12.json")).unwrap();
        let ending: Vec<&serde_json::Value> = json["windows"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|w| w["aumid"].as_str().unwrap().ends_with(".SystemProfile"))
            .collect();
        let kinds: Vec<&str> = ending.iter().map(|w| w["kind"].as_str().unwrap()).collect();
        assert_eq!(ending.len(), 4, "the picker, the SystemProfile folder, the --app window, a second copy's picker: {kinds:?}");
        for w in ending {
            assert!(w["lock_in_counts"].as_bool().unwrap(), "{}", w["kind"]);
        }
        assert!(counts_as_browser_window(&win("Google Chrome", FRAME, 0, false, CW)), "the picker is a plain browser frame");
    }

    #[test]
    fn a_covered_browser_with_every_extra_surface_open_is_still_covered() {
        // One tabbed window, a PWA and undocked DevTools: Web Guard counts 3.
        // Add every surface it doesn't count: the total here stays 3.
        let all = [
            win("Tab - Google Chrome", FRAME, 0, false, CW),
            win("Spotify", FRAME, 0, false, CW),
            win("DevTools - x", FRAME, 0, false, CW),
            win("Lock-In Web Guard", POPUP, 0, true, CW),
            win("Picture in picture", POPUP, WS_EX_TOPMOST, false, CW),
            win("Cast", POPUP, 0, true, CW),
            win("Print", POPUP | WS_CAPTION, 0, true, "#32770"),
            win("Save As", POPUP | WS_CAPTION, 0, true, "#32770"),
            win("Downloads", POPUP, 0, true, CW),
        ];
        let counted = all.iter().filter(|w| counts_as_browser_window(w)).count() as u32;
        assert_eq!(counted, 3);
        let beat = crate::heartbeat::Beat {
            at: 1_000, incognito_allowed: true, uid: Some("u1".into()), root: 10, profile: Some("p1".into()),
            windows: Some(3), locked: Some(true), host_access: Some(true), told_active: true, replied_active: true,
        };
        let v = crate::coverage::brand(&[crate::coverage::Instance::new(10, counted)], &[beat], Some("u1"), 2_000, crate::heartbeat::FRESH_MS);
        assert_eq!(v.gap, None);
    }
}

/// Diagnostic for the laptop checklist: `cargo test --lib -- --ignored
/// window_counts_on_this_pc --nocapture` prints, per running browser
/// instance, how many windows Lock-In counts. Counts only, no titles.
#[cfg(test)]
mod diagnostics {
    #[test]
    #[ignore]
    fn window_counts_on_this_pc() {
        let sys = super::refreshed();
        let counts = super::chromium_windows_by_pid();
        for (brand, roots) in super::instances(&sys, &std::collections::HashSet::new()) {
            for root in roots {
                println!("{brand} instance {root}: {} window(s) counted", counts.get(&root).copied().unwrap_or(0));
                // Each Chromium-class window this process shows, counted or not. No titles.
                let mut n = 0;
                for (pid, hwnd, w) in super::top_level_windows_with_handles() {
                    if pid != root || !w.visible || w.class != "Chrome_WidgetWin_1" || w.title_len == 0 {
                        continue;
                    }
                    n += 1;
                    println!(
                        "  window {n}: counted={} class={} style=0x{:08X} ex_style=0x{:08X} owner={} cloaked={} has_maximize={} has_minimize={} aumid={}",
                        if super::counts_as_browser_window(&w) { "yes" } else { "no" },
                        w.class, w.style, w.ex_style,
                        if w.owned { "yes" } else { "none" },
                        w.cloaked,
                        w.style & WS_MAXIMIZEBOX != 0,
                        w.style & WS_MINIMIZEBOX != 0,
                        super::app_user_model_id(hwnd).unwrap_or_else(|| "(none)".into()),
                    );
                }
            }
        }
    }

    const WS_MAXIMIZEBOX: u32 = 0x0001_0000;
    const WS_MINIMIZEBOX: u32 = 0x0002_0000;
}
