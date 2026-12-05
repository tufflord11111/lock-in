//! Which profile folders of a Chromium browser are open, and which of them run
//! Web Guard, read from the browser's own files.
//!
//! For the warning's words and the lockdown log only, never for deciding
//! whether to close: Local State is written lazily and can lag, and anything
//! on disk can be edited. The close decision is coverage.rs, from check-ins
//! and Windows' own window count.
//!
//! Only folder names Chrome makes itself ("Default", "Profile 7") ever leave
//! this module. A profile's display name, its account and anything it has open
//! are never read into anything that is kept.

use std::path::{Path, PathBuf};

/// A profile folder name, kept only when it's one Chrome makes itself.
#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
pub struct ProfileDir(String);

const OTHER: &str = "other";

impl ProfileDir {
    /// "Default" or "Profile " and 1 to 4 ASCII digits; anything else is "other".
    pub fn from_folder(name: &str) -> ProfileDir {
        if name == "Default" {
            return ProfileDir("Default".into());
        }
        if let Some(n) = name.strip_prefix("Profile ") {
            if (1..=4).contains(&n.len()) && n.bytes().all(|b| b.is_ascii_digit()) {
                return ProfileDir(format!("Profile {n}"));
            }
        }
        ProfileDir(OTHER.into())
    }

    pub fn is_other(&self) -> bool {
        self.0 == OTHER
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }
}

/// The open profile folders of one browser and what Web Guard is doing in each.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct Profiles {
    /// Every open folder; a name Chrome didn't make shows as "other".
    pub open: Vec<ProfileDir>,
    /// Open folders with Web Guard installed and enabled.
    pub with_web_guard: Vec<ProfileDir>,
    /// Of those, the ones where Web Guard isn't allowed in Incognito.
    pub incognito_off: Vec<ProfileDir>,
    /// Of those, the ones whose Web Guard is older than 1.3.1 (as last
    /// installed: Chrome updates a profile's copy when it's opened).
    pub old_web_guard: Vec<ProfileDir>,
}

impl Profiles {
    /// Open folders Chrome named itself that have no enabled Web Guard.
    pub fn without_web_guard(&self) -> Vec<ProfileDir> {
        self.open.iter().filter(|p| !p.is_other() && !self.with_web_guard.contains(p)).cloned().collect()
    }

    /// An open folder whose Web Guard state is unknown (a name Chrome didn't make).
    pub fn any_unknown(&self) -> bool {
        self.open.iter().any(ProfileDir::is_other)
    }
}

/// The default user-data folder of a browser that runs Web Guard.
pub fn user_data_dir(browser: &str, local_app_data: &Path) -> Option<PathBuf> {
    let rel = match browser {
        "chrome" => r"Google\Chrome\User Data",
        "edge" => r"Microsoft\Edge\User Data",
        "brave" => r"BraveSoftware\Brave-Browser\User Data",
        _ => return None,
    };
    Some(local_app_data.join(rel))
}

/// `profile.last_active_profiles` from Local State: the folders open now
/// (Chrome updates it as profile windows open and close).
pub fn open_profiles(local_state: &str) -> Option<Vec<String>> {
    let v: serde_json::Value = serde_json::from_str(local_state).ok()?;
    let list = v.pointer("/profile/last_active_profiles")?.as_array()?;
    Some(list.iter().filter_map(|x| x.as_str().map(str::to_string)).collect())
}

/// Web Guard in one profile, from its Preferences files.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct InProfile {
    pub enabled: bool,
    pub incognito: bool,
    /// From its manifest: older than 1.3.1, which counts windows.
    pub old: bool,
}

/// "1.2.5" is older than 1.3.1; anything unreadable isn't called old.
pub fn older_than_1_3_1(version: &str) -> bool {
    let parts: Vec<u32> = version.split('.').map_while(|p| p.parse().ok()).collect();
    parts.len() >= 2 && (parts[0], parts[1], parts.get(2).copied().unwrap_or(0)) < (1, 3, 1)
}

/// Web Guard's entry under `extensions.settings` in a profile's Secure
/// Preferences or Preferences, under any of these ids. Enabled when it has no
/// disable reason (and isn't the old `state: 0`). None when it isn't there.
pub fn web_guard_in(prefs: &[&str], ids: &[String]) -> Option<InProfile> {
    let mut found: Option<InProfile> = None;
    for text in prefs {
        let Ok(v) = serde_json::from_str::<serde_json::Value>(text) else { continue };
        let Some(settings) = v.pointer("/extensions/settings") else { continue };
        for id in ids {
            let Some(e) = settings.get(id.as_str()) else { continue };
            let reasons = match e.get("disable_reasons") {
                Some(serde_json::Value::Array(a)) => !a.is_empty(),
                Some(serde_json::Value::Number(n)) => n.as_u64().unwrap_or(1) != 0,
                _ => false,
            };
            let enabled = !reasons && e.get("state").and_then(|s| s.as_u64()) != Some(0);
            let incognito = e.get("incognito").and_then(|x| x.as_bool()) == Some(true);
            let old = e.pointer("/manifest/version").and_then(|x| x.as_str()).is_some_and(older_than_1_3_1);
            let this = InProfile { enabled, incognito, old };
            found = Some(match found {
                // Store copy and a test copy: the profile runs Web Guard if either is on.
                Some(f) if f.enabled && !this.enabled => f,
                Some(f) if f.enabled && this.enabled => {
                    InProfile { enabled: true, incognito: f.incognito || this.incognito, old: f.old && this.old }
                }
                _ => this,
            });
        }
    }
    found
}

/// Build Profiles from Local State and each open folder's Preferences, read
/// through `read` (a path relative to the user-data folder). Only folders
/// Chrome named itself are opened.
pub fn profiles_from(read: &dyn Fn(&str) -> Option<String>, ids: &[String]) -> Option<Profiles> {
    let open = open_profiles(&read("Local State")?)?;
    let mut p = Profiles::default();
    for name in open {
        let dir = ProfileDir::from_folder(&name);
        if !p.open.contains(&dir) {
            p.open.push(dir.clone());
        }
        if dir.is_other() {
            continue;
        }
        let secure = read(&format!(r"{}\Secure Preferences", dir.as_str()));
        let plain = read(&format!(r"{}\Preferences", dir.as_str()));
        let texts: Vec<&str> = [secure.as_deref(), plain.as_deref()].into_iter().flatten().collect();
        if let Some(wg) = web_guard_in(&texts, ids) {
            if wg.enabled {
                p.with_web_guard.push(dir.clone());
                if wg.old {
                    p.old_web_guard.push(dir.clone());
                }
                if !wg.incognito {
                    p.incognito_off.push(dir);
                }
            }
        }
    }
    Some(p)
}

/// Profiles of this browser's default user-data folder, if it can be read.
pub fn read(browser: &str, ids: &[String]) -> Option<Profiles> {
    let base = std::env::var_os("LOCALAPPDATA")?;
    let root = user_data_dir(browser, Path::new(&base))?;
    profiles_from(&|rel: &str| std::fs::read_to_string(root.join(rel)).ok(), ids)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    const STORE: &str = "pcmcaccnegefcjhdabjjfhaakjfeocea";
    const UNPACKED: &str = "cnfjklljlcihjgemdcemdohebfmmoljb";

    fn ids() -> Vec<String> {
        vec![STORE.to_string()]
    }

    #[test]
    fn only_folder_names_chrome_makes_are_kept() {
        for ok in ["Default", "Profile 1", "Profile 13", "Profile 9999"] {
            assert_eq!(ProfileDir::from_folder(ok).as_str(), ok);
        }
        for bad in [
            "default", " Default", "Default ", "Profile", "Profile ", "Profile 12345", "Profile -1", "profile 3",
            "Profile 1 ", "Profile\t1", "Profile ١٢", "Profile 0x1", "Guest Profile", "System Profile", "Jane's work",
            "https://youtube.com", "..\\..\\x", "Profile 2\nlockdown-closed",
        ] {
            assert!(ProfileDir::from_folder(bad).is_other(), "{bad:?}");
        }
    }

    #[test]
    fn web_guard_is_found_enabled_or_disabled_with_its_incognito_setting() {
        // As on the 3 Dec PC: the Store copy on, a test copy disabled.
        let secure = format!(
            r#"{{"extensions":{{"settings":{{"{STORE}":{{"location":1,"disable_reasons":[],"manifest":{{"name":"Lock-In Web Guard","version":"1.3.1"}}}},"{UNPACKED}":{{"location":4,"disable_reasons":[16777216],"incognito":true}}}}}}}}"#
        );
        let both = vec![STORE.to_string(), UNPACKED.to_string()];
        assert_eq!(web_guard_in(&[&secure], &both), Some(InProfile { enabled: true, incognito: false, old: false }));
        assert_eq!(web_guard_in(&[&secure], &[UNPACKED.to_string()]), Some(InProfile { enabled: false, incognito: true, old: false }));
        let old = format!(r#"{{"extensions":{{"settings":{{"{STORE}":{{"disable_reasons":[],"manifest":{{"version":"1.2.5"}}}}}}}}}}"#);
        assert_eq!(web_guard_in(&[&old], &ids()).map(|w| w.old), Some(true));
        let off = format!(r#"{{"extensions":{{"settings":{{"{STORE}":{{"state":0}}}}}}}}"#);
        assert_eq!(web_guard_in(&[&off], &ids()).map(|w| w.enabled), Some(false));
        assert_eq!(web_guard_in(&[r#"{"extensions":{"settings":{}}}"#, "not json"], &ids()), None);
    }

    fn fixture() -> HashMap<String, String> {
        let wg = |incognito: bool| {
            format!(r#"{{"extensions":{{"settings":{{"{STORE}":{{"disable_reasons":[],"incognito":{incognito}}}}}}}}}"#)
        };
        HashMap::from([
            (
                "Local State".to_string(),
                r#"{"profile":{"last_active_profiles":["Default","Profile 13","Profile 2","Jane (Work)"],
                   "info_cache":{"Default":{"name":"Jane Doe","user_name":"jane@example.com"},"Profile 13":{"name":"Work"}}}}"#
                    .to_string(),
            ),
            (r"Default\Secure Preferences".to_string(), wg(false)),
            (r"Profile 2\Preferences".to_string(), wg(true)),
            (r"Profile 13\Secure Preferences".to_string(), r#"{"extensions":{"settings":{}}}"#.to_string()),
        ])
    }

    #[test]
    fn open_profiles_come_from_local_state_by_folder_only() {
        let files = fixture();
        let p = profiles_from(&|rel: &str| files.get(rel).cloned(), &ids()).unwrap();
        let names = |v: &[ProfileDir]| v.iter().map(|d| d.as_str().to_string()).collect::<Vec<_>>();
        assert_eq!(names(&p.open), ["Default", "Profile 13", "Profile 2", "other"]);
        assert_eq!(names(&p.with_web_guard), ["Default", "Profile 2"]);
        assert_eq!(names(&p.incognito_off), ["Default"]);
        assert_eq!(names(&p.without_web_guard()), ["Profile 13"]);
        assert!(p.any_unknown());
        let all = format!("{p:?}");
        assert!(!all.contains("Jane") && !all.contains("Work") && !all.contains('@'), "{all}");
    }

    #[test]
    fn versions_before_1_3_1_are_old() {
        for v in ["1.2.5", "1.3.0", "1.2", "0.9.9"] {
            assert!(older_than_1_3_1(v), "{v}");
        }
        for v in ["1.3.1", "1.3.2", "1.4", "2.0.0", "", "x"] {
            assert!(!older_than_1_3_1(v), "{v}");
        }
    }

    #[test]
    fn no_local_state_means_nothing_is_known() {
        assert_eq!(profiles_from(&|_: &str| None, &ids()), None);
        assert_eq!(open_profiles(r#"{"profile":{}}"#), None);
    }

    #[test]
    fn only_browsers_that_take_web_guard_have_a_folder() {
        let base = Path::new(r"C:\Users\x\AppData\Local");
        assert!(user_data_dir("chrome", base).unwrap().ends_with(r"Google\Chrome\User Data"));
        assert!(user_data_dir("edge", base).is_some() && user_data_dir("brave", base).is_some());
        assert!(user_data_dir("firefox", base).is_none() && user_data_dir("opera", base).is_none());
    }
}
