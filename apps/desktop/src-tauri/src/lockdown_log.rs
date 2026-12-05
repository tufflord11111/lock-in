//! What lockdown writes to ui-events.log about each browser it acts on.
//!
//! A release build has no console, so this line is the only record of why a
//! browser was warned or closed. Every field is an enum, an integer, a known
//! browser id or a profile folder name Chrome makes itself ("Default",
//! "Profile 7", else "other"): never a display name, URL, window title,
//! account or Web Guard's random profile id.

use crate::browsers;
use crate::chrome_profiles::{ProfileDir, Profiles};
use crate::coverage::{Detail, Gap};
use crate::lockdown_reason::Reason;

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Kind {
    /// The session's first lockdown tick, one line per running browser.
    Start,
    Warned,
    SoftClose,
    Closed,
    /// A warned browser covered before the close. gap= and reason= are the
    /// warning's (what cleared); the counts are the covered state's.
    Cleared,
}

impl Kind {
    pub fn event(self) -> &'static str {
        match self {
            Kind::Start => "lockdown-start",
            Kind::Warned => "lockdown-warned",
            Kind::SoftClose => "lockdown-soft-close",
            Kind::Closed => "lockdown-closed",
            Kind::Cleared => "lockdown-cleared",
        }
    }
}

/// How a closed browser went: it exited after WM_CLOSE, or was terminated.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum How {
    WmClose,
    Terminated,
}

/// Whether the warning was shown.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Toast {
    Shown,
    /// No visible window, so nothing on screen to warn about (it still closes).
    NoWindow,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Snapshot {
    /// None: no browser was running at the session's start.
    pub browser: Option<&'static str>,
    pub gap: Option<Gap>,
    /// What the warning told the person, when it could say more than the gap.
    pub reason: Option<Reason>,
    pub detail: Detail,
    pub session_age_ms: u64,
    /// From Local State; None when it couldn't be read or the browser has none.
    pub profiles: Option<Profiles>,
    pub toast: Option<Toast>,
    pub how: Option<How>,
}

pub fn gap_name(gap: Option<Gap>) -> &'static str {
    match gap {
        None => "none",
        Some(Gap::NoBeat) => "no-beat",
        Some(Gap::SiteAccess) => "site-access",
        Some(Gap::UnseenIncognito) => "unseen-incognito",
        Some(Gap::NotLocked) => "not-locked",
        Some(Gap::UnseenWindows) => "unseen-windows",
        Some(Gap::OldWebGuard) => "old-web-guard",
    }
}

fn browser_token(id: Option<&str>) -> &'static str {
    match id {
        None => "none",
        Some(id) => browsers::KNOWN.iter().find(|b| b.id == id).map_or("other", |b| b.id),
    }
}

fn dirs(list: &[ProfileDir]) -> String {
    if list.is_empty() {
        return "-".into();
    }
    // Re-filtered here too, so nothing but Chrome's own names can be written.
    list.iter()
        .map(|d| ProfileDir::from_folder(d.as_str()).as_str().replace(' ', "_"))
        .collect::<Vec<_>>()
        .join(",")
}

/// The lockdown-cleared line: the counts as they are now that it's covered,
/// with the gap and reason it was warned for (now's are "none"). None when the
/// warning wasn't seen, which leaves gap=none reason=-.
pub fn cleared(now: Snapshot, warned: Option<(Option<Gap>, Option<Reason>)>) -> Snapshot {
    match warned {
        Some((gap, reason)) => Snapshot { gap, reason, ..now },
        None => Snapshot { gap: None, reason: None, ..now },
    }
}

/// The fields after "<time> <event> -", space-separated key=value.
pub fn render(s: &Snapshot) -> String {
    let d = &s.detail;
    let mut f = vec![
        format!("browser={}", browser_token(s.browser)),
        format!("gap={}", gap_name(s.gap)),
        format!("reason={}", s.reason.as_ref().map_or("-", Reason::token)),
        format!("session_age_ms={}", s.session_age_ms),
        format!("instances={}", d.instances),
        format!("windows={}", d.windows),
        format!("windows_seen={}", d.windows_seen),
        format!("checkins_fresh={}", d.fresh),
        format!("checkins_stale={}", d.stale),
        format!("checkins_other_account={}", d.other_account),
        format!("checkins_old_web_guard={}", d.old_copies),
        format!("oldest_checkin_age_ms={}", d.oldest_age_ms.map_or("-".to_string(), |a| a.to_string())),
    ];
    match &s.profiles {
        Some(p) => {
            f.push(format!("profiles_open={}", dirs(&p.open)));
            f.push(format!("profiles_with_web_guard={}", dirs(&p.with_web_guard)));
            f.push(format!("profiles_web_guard_incognito_off={}", dirs(&p.incognito_off)));
            f.push(format!("profiles_old_web_guard={}", dirs(&p.old_web_guard)));
        }
        None => f.push("profiles_open=unknown".into()),
    }
    if let Some(t) = s.toast {
        f.push(format!("toast={}", match t { Toast::Shown => "shown", Toast::NoWindow => "no-window" }));
    }
    if let Some(h) = s.how {
        let (how, exited) = match h { How::WmClose => ("wm_close", "yes"), How::Terminated => ("terminated", "no") };
        f.push(format!("how={how}"));
        f.push(format!("exited_after_soft_close={exited}"));
    }
    f.join(" ")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn snap(profiles: Option<Profiles>) -> Snapshot {
        Snapshot {
            browser: Some("chrome"),
            gap: Some(Gap::UnseenIncognito),
            reason: Some(Reason::ProfileWithoutWebGuard(vec![ProfileDir::from_folder("Profile 13")])),
            detail: Detail { instances: 1, windows: 3, windows_seen: 2, fresh: 1, stale: 0, other_account: 0, old_copies: 0, oldest_age_ms: Some(4_000) },
            session_age_ms: 5_000,
            profiles,
            toast: Some(Toast::Shown),
            how: None,
        }
    }

    #[test]
    fn a_warning_line_has_the_reason_counts_and_folders() {
        let p = Profiles {
            open: vec![ProfileDir::from_folder("Default"), ProfileDir::from_folder("Profile 13")],
            with_web_guard: vec![ProfileDir::from_folder("Default")],
            incognito_off: vec![ProfileDir::from_folder("Default")],
            old_web_guard: vec![],
        };
        assert_eq!(
            render(&snap(Some(p))),
            "browser=chrome gap=unseen-incognito reason=profile-without-web-guard session_age_ms=5000 instances=1 windows=3 windows_seen=2 \
             checkins_fresh=1 checkins_stale=0 checkins_other_account=0 checkins_old_web_guard=0 oldest_checkin_age_ms=4000 \
             profiles_open=Default,Profile_13 profiles_with_web_guard=Default profiles_web_guard_incognito_off=Default profiles_old_web_guard=- toast=shown"
        );
        let mut closed = snap(None);
        closed.toast = None;
        closed.how = Some(How::Terminated);
        assert!(render(&closed).ends_with("profiles_open=unknown how=terminated exited_after_soft_close=no"));
        closed.how = Some(How::WmClose);
        assert!(render(&closed).ends_with("how=wm_close exited_after_soft_close=yes"));
        assert_eq!(Kind::SoftClose.event(), "lockdown-soft-close");
    }

    /// Tiny deterministic generator, so the fuzz needs no crate.
    fn lcg(seed: &mut u64) -> u64 {
        *seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1442695040888963407);
        *seed >> 33
    }

    #[test]
    fn a_snapshot_never_carries_a_display_name_url_or_title() {
        let tricky = [
            "Jane Doe", "Work (Jane)", "https://youtube.com/watch?v=x", "Profile 2 https://evil.example", "Profile 2\nlockdown-closed - x",
            "Profile 12345", "Profile ١٢", "profile 3", "Default\r", " Default", "Profile 0x1", "Profile -1", "..\\..\\Windows",
            "Profile 2=gap", "Profile 2,Default", "YouTube - Google Chrome", "jane@example.com", "Profile\u{00a0}2", "Ｐrofile 2",
        ];
        let alphabet: Vec<char> = "abcXYZ 012349=,.-_:/\\\n\r\t@?&#\"'()١Ｐé".chars().collect();
        let mut seed = 7u64;
        let mut names: Vec<String> = tricky.iter().map(|s| s.to_string()).collect();
        for _ in 0..2_000 {
            let len = (lcg(&mut seed) % 24) as usize;
            let mut s: String = (0..len).map(|_| alphabet[(lcg(&mut seed) as usize) % alphabet.len()]).collect();
            if lcg(&mut seed) % 3 == 0 {
                s = format!("Profile {s}");
            }
            names.push(s);
        }
        for name in &names {
            let dir = ProfileDir::from_folder(name);
            let p = Profiles { open: vec![dir.clone(), ProfileDir::from_folder("Profile 7")], with_web_guard: vec![dir.clone()], incognito_off: vec![dir.clone()], old_web_guard: vec![dir] };
            let line = render(&snap(Some(p)));
            assert!(line.chars().all(|c| c.is_ascii_alphanumeric() || "=_,- ".contains(c)), "{name:?} -> {line}");
            for field in line.split(' ') {
                let (key, value) = field.split_once('=').expect(field);
                if key.starts_with("profiles_") {
                    for v in value.split(',') {
                        let ok = v == "-" || v == "Default" || v == "other" || v == "unknown"
                            || v.strip_prefix("Profile_").is_some_and(|n| (1..=4).contains(&n.len()) && n.bytes().all(|b| b.is_ascii_digit()));
                        assert!(ok, "{name:?} -> {field}");
                    }
                }
            }
            // A folder that isn't Chrome's own shape shows as "other", whatever it held.
            let kept = !ProfileDir::from_folder(name).is_other();
            if !kept {
                assert!(line.contains("profiles_with_web_guard=other"), "{name:?} -> {line}");
            }
        }
    }

    #[test]
    fn a_cleared_line_names_the_gap_that_cleared_with_the_covered_counts() {
        let p = Profiles {
            open: vec![ProfileDir::from_folder("Default"), ProfileDir::from_folder("Jane Doe")],
            with_web_guard: vec![ProfileDir::from_folder("Default")],
            incognito_off: vec![],
            old_web_guard: vec![],
        };
        // Now: covered, so no gap of its own; one fresh check-in, 7 s into the session.
        let now = Snapshot {
            gap: None,
            reason: None,
            detail: Detail { instances: 1, windows: 2, windows_seen: 2, fresh: 1, stale: 0, other_account: 0, old_copies: 0, oldest_age_ms: Some(300) },
            session_age_ms: 7_000,
            toast: None,
            profiles: Some(p),
            ..snap(None)
        };
        let warned = (Some(Gap::NoBeat), Some(Reason::ProfileWithoutWebGuard(vec![ProfileDir::from_folder("Profile 13")])));
        let line = render(&cleared(now.clone(), Some(warned)));
        assert_eq!(
            line,
            "browser=chrome gap=no-beat reason=profile-without-web-guard session_age_ms=7000 instances=1 windows=2 windows_seen=2 \
             checkins_fresh=1 checkins_stale=0 checkins_other_account=0 checkins_old_web_guard=0 oldest_checkin_age_ms=300 \
             profiles_open=Default,other profiles_with_web_guard=Default profiles_web_guard_incognito_off=- profiles_old_web_guard=-"
        );
        assert!(!line.contains("Jane"));
        assert!(render(&cleared(now, None)).starts_with("browser=chrome gap=none reason=- "));
        assert_eq!(Kind::Cleared.event(), "lockdown-cleared");
    }

    #[test]
    fn an_unknown_browser_id_is_written_as_other() {
        let mut s = snap(None);
        s.browser = Some("not a browser\nx");
        assert!(render(&s).starts_with("browser=other "));
        s.browser = None;
        assert!(render(&s).starts_with("browser=none "));
    }
}
