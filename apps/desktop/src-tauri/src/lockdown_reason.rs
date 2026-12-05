//! Why a browser isn't covered, in words a person can act on.
//!
//! Built from the verdict (coverage.rs) plus what the browser's own files say
//! about its open profiles (chrome_profiles.rs). That second part only
//! chooses the words: the decision to warn and close is already made from
//! check-ins and Windows' window count, and never reads Local State.

use crate::chrome_profiles::{ProfileDir, Profiles};
use crate::coverage::{Detail, Gap};

#[derive(Debug, Clone, PartialEq)]
pub enum Reason {
    /// Open profile folders with no enabled Web Guard.
    ProfileWithoutWebGuard(Vec<ProfileDir>),
    /// Web Guard checks in from a profile but is signed out or on another account.
    OtherAccount,
    /// Every open profile has Web Guard and one isn't allowed in Incognito.
    Incognito,
    /// Every open profile has Web Guard, allowed in Incognito: a window no
    /// extension can see (a Guest window, the profile picker).
    UnknownWindow,
    /// Another copy of the browser, from its own folder, with no check-in.
    SecondCopy,
    /// Web Guard before 1.3.1 in a profile (named when its files say which).
    OldWebGuard(Vec<ProfileDir>),
}

impl Reason {
    /// For the log line.
    pub fn token(&self) -> &'static str {
        match self {
            Reason::ProfileWithoutWebGuard(_) => "profile-without-web-guard",
            Reason::OtherAccount => "other-account",
            Reason::Incognito => "incognito",
            Reason::UnknownWindow => "unknown-window",
            Reason::SecondCopy => "second-copy",
            Reason::OldWebGuard(_) => "old-web-guard",
        }
    }
}

/// The reason behind a window or instance gap, when one can be told. None
/// means the general text for the gap (as in 1.3.1).
pub fn classify(gap: Option<Gap>, d: &Detail, profiles: Option<&Profiles>) -> Option<Reason> {
    match gap? {
        Gap::UnseenWindows | Gap::UnseenIncognito => {
            if let Some(p) = profiles {
                let without = p.without_web_guard();
                if !without.is_empty() {
                    return Some(Reason::ProfileWithoutWebGuard(without));
                }
            }
            if d.other_account > 0 {
                return Some(Reason::OtherAccount);
            }
            let p = profiles?;
            // A folder whose state isn't known could be either: say it generally.
            if p.any_unknown() || p.open.is_empty() {
                return None;
            }
            if !p.incognito_off.is_empty() {
                Some(Reason::Incognito)
            } else {
                Some(Reason::UnknownWindow)
            }
        }
        Gap::OldWebGuard => {
            // A profile with no Web Guard at all is the plainer thing to fix.
            if let Some(without) = profiles.map(Profiles::without_web_guard).filter(|w| !w.is_empty()) {
                return Some(Reason::ProfileWithoutWebGuard(without));
            }
            Some(Reason::OldWebGuard(profiles.map(|p| p.old_web_guard.clone()).unwrap_or_default()))
        }
        // Some instance checks in and another doesn't: a second copy.
        Gap::NoBeat if d.instances > 1 && d.fresh > 0 => Some(Reason::SecondCopy),
        _ => None,
    }
}

fn quoted(dirs: &[ProfileDir]) -> String {
    let q: Vec<String> = dirs.iter().map(|d| format!("'{}'", d.as_str())).collect();
    match q.len() {
        0 => String::new(),
        1 => q[0].clone(),
        n => format!("{} and {}", q[..n - 1].join(", "), q[n - 1]),
    }
}

/// What to do about it, without the countdown: shared by the warning and the Start dialog.
fn fix(name: &str, reason: &Reason) -> String {
    match reason {
        Reason::ProfileWithoutWebGuard(dirs) if dirs.len() == 1 => {
            format!("{name} profile {} doesn't have Web Guard. Add it there, or close that profile's windows.", quoted(dirs))
        }
        Reason::ProfileWithoutWebGuard(dirs) => {
            format!("{name} profiles {} don't have Web Guard. Add it there, or close those profiles' windows.", quoted(dirs))
        }
        Reason::OtherAccount => format!(
            "Web Guard in another {name} profile is signed out or signed in to a different account. Sign in there with this account, or close that profile's windows."
        ),
        Reason::Incognito => format!(
            "{name} has a window Web Guard can't see, most likely an Incognito window: Web Guard isn't allowed in Incognito. Close it, or turn on \"Allow in Incognito\" for Lock-In Web Guard in {name}'s extension settings."
        ),
        Reason::UnknownWindow => format!(
            "{name} has a window Web Guard can't see, such as a Guest window or {name}'s profile picker. Close it to keep {name} open."
        ),
        Reason::OldWebGuard(dirs) if !dirs.is_empty() => format!(
            "Web Guard in {name} profile {} is an older version that can't count its windows. Update Web Guard in this profile, or close that profile's windows.",
            quoted(dirs)
        ),
        Reason::OldWebGuard(_) => format!(
            "Web Guard in one of {name}'s profiles is an older version that can't count its windows. Update Web Guard in this profile, or close that profile's windows."
        ),
        Reason::SecondCopy => format!(
            "{name} is also running from a separate folder where Web Guard isn't checking in. Close that copy to keep this one open."
        ),
    }
}

/// The 10-second warning.
pub fn warning_text(name: &str, reason: &Reason) -> String {
    format!("{} Otherwise {name} closes in 10 seconds. Save anything you've typed.", fix(name, reason))
}

/// The Start dialog's line, before anything is counting down.
pub fn dialog_text(name: &str, reason: &Reason) -> String {
    format!("{} Otherwise it's closed after a 10 second warning.", fix(name, reason))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dirs(names: &[&str]) -> Vec<ProfileDir> {
        names.iter().map(|n| ProfileDir::from_folder(n)).collect()
    }

    fn profiles(open: &[&str], with: &[&str], incognito_off: &[&str]) -> Profiles {
        Profiles { open: dirs(open), with_web_guard: dirs(with), incognito_off: dirs(incognito_off), old_web_guard: vec![] }
    }

    fn short(other_account: u32) -> Detail {
        Detail { instances: 1, windows: 2, windows_seen: 1, fresh: 1, other_account, ..Detail::default() }
    }

    #[test]
    fn the_3_dec_case_names_the_profile_not_incognito() {
        // Default's Web Guard has Incognito off, so the gap is UnseenIncognito,
        // but the window is Profile 13's, which has no Web Guard.
        let p = profiles(&["Default", "Profile 13"], &["Default"], &["Default"]);
        let r = classify(Some(Gap::UnseenIncognito), &short(0), Some(&p)).unwrap();
        assert_eq!(r, Reason::ProfileWithoutWebGuard(dirs(&["Profile 13"])));
        assert_eq!(
            warning_text("Chrome", &r),
            "Chrome profile 'Profile 13' doesn't have Web Guard. Add it there, or close that profile's windows. Otherwise Chrome closes in 10 seconds. Save anything you've typed."
        );
        let two = Reason::ProfileWithoutWebGuard(dirs(&["Profile 2", "Profile 13"]));
        assert!(dialog_text("Edge", &two).starts_with("Edge profiles 'Profile 2' and 'Profile 13' don't have Web Guard."));
    }

    #[test]
    fn incognito_is_named_only_when_every_open_profile_has_web_guard() {
        let all = profiles(&["Default", "Profile 2"], &["Default", "Profile 2"], &["Profile 2"]);
        assert_eq!(classify(Some(Gap::UnseenIncognito), &short(0), Some(&all)), Some(Reason::Incognito));
        let missing = profiles(&["Default", "Profile 2"], &["Default"], &["Default"]);
        assert_ne!(classify(Some(Gap::UnseenIncognito), &short(0), Some(&missing)), Some(Reason::Incognito));
        // A folder Chrome didn't name: unknown, so the general text.
        let unknown = profiles(&["Default", "Jane"], &["Default"], &["Default"]);
        assert_eq!(classify(Some(Gap::UnseenIncognito), &short(0), Some(&unknown)), None);
    }

    #[test]
    fn web_guard_on_another_account_in_a_profile_is_named() {
        let p = profiles(&["Default", "Profile 2"], &["Default", "Profile 2"], &[]);
        assert_eq!(classify(Some(Gap::UnseenWindows), &short(1), Some(&p)), Some(Reason::OtherAccount));
        // Known from the check-ins alone, without Local State.
        assert_eq!(classify(Some(Gap::UnseenWindows), &short(1), None), Some(Reason::OtherAccount));
    }

    #[test]
    fn every_profile_covered_and_still_short_is_a_window_no_extension_sees() {
        let p = profiles(&["Default"], &["Default"], &[]);
        let r = classify(Some(Gap::UnseenWindows), &short(0), Some(&p)).unwrap();
        assert_eq!(r, Reason::UnknownWindow);
        assert!(warning_text("Chrome", &r).contains("such as a Guest window or Chrome's profile picker. Close it to keep Chrome open."));
        assert_eq!(classify(Some(Gap::UnseenWindows), &short(0), None), None, "no Local State: general text");
    }

    #[test]
    fn a_second_copy_is_named_only_when_another_instance_checks_in() {
        let two = Detail { instances: 2, fresh: 1, ..Detail::default() };
        assert_eq!(classify(Some(Gap::NoBeat), &two, None), Some(Reason::SecondCopy));
        let none = Detail { instances: 2, fresh: 0, ..Detail::default() };
        assert_eq!(classify(Some(Gap::NoBeat), &none, None), None);
        let one = Detail { instances: 1, fresh: 0, ..Detail::default() };
        assert_eq!(classify(Some(Gap::NoBeat), &one, None), None);
        assert_eq!(classify(None, &two, None), None);
        assert_eq!(classify(Some(Gap::SiteAccess), &two, None), None);
    }

    #[test]
    fn an_old_web_guard_is_asked_to_update_in_its_profile() {
        let mut p = profiles(&["Default", "Profile 2"], &["Default", "Profile 2"], &[]);
        p.old_web_guard = dirs(&["Profile 2"]);
        let r = classify(Some(Gap::OldWebGuard), &short(0), Some(&p)).unwrap();
        assert_eq!(r, Reason::OldWebGuard(dirs(&["Profile 2"])));
        let m = warning_text("Chrome", &r);
        assert!(m.starts_with("Web Guard in Chrome profile 'Profile 2' is an older version") && m.contains("Update Web Guard in this profile"), "{m}");
        // Without Local State: still asked, without a name.
        let r = classify(Some(Gap::OldWebGuard), &short(0), None).unwrap();
        assert!(warning_text("Chrome", &r).contains("Update Web Guard in this profile"));
        // A profile with no Web Guard at all comes first.
        let p = profiles(&["Default", "Profile 13"], &["Default"], &[]);
        assert_eq!(classify(Some(Gap::OldWebGuard), &short(0), Some(&p)), Some(Reason::ProfileWithoutWebGuard(dirs(&["Profile 13"]))));
    }

    #[test]
    fn no_message_says_blocking_cant_be_turned_off() {
        let reasons = [
            Reason::ProfileWithoutWebGuard(dirs(&["Profile 13"])),
            Reason::ProfileWithoutWebGuard(dirs(&["Default", "Profile 2"])),
            Reason::OtherAccount,
            Reason::Incognito,
            Reason::UnknownWindow,
            Reason::SecondCopy,
            Reason::OldWebGuard(vec![]),
            Reason::OldWebGuard(dirs(&["Profile 2"])),
        ];
        for name in ["Chrome", "Edge", "Brave"] {
            for r in &reasons {
                for text in [warning_text(name, r), dialog_text(name, r)] {
                    let lower = text.to_lowercase();
                    for banned in ["can't turn", "cannot turn", "can't be turned off", "no override", "no off switch", "can't be stopped"] {
                        assert!(!lower.contains(banned), "{text}");
                    }
                    assert!(!text.contains("other\'"), "never names a folder it couldn't read: {text}");
                }
            }
        }
    }
}
