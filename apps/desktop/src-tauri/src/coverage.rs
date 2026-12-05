//! Is every part of a running browser covered by a live Web Guard?
//!
//! A browser is covered when each of its instances (one per user-data-dir,
//! attest.rs) has a fresh beat for this session's account, and, from Web Guard
//! 1.3.1 on, its beats together see at least as many windows as Windows shows
//! for that instance. A Guest window, a second profile without Web Guard, or
//! an Incognito window Web Guard isn't allowed in is a window no beat counts,
//! so the browser isn't covered and lockdown warns and closes it as usual.
//!
//! Pure, so it can be tested without a browser.

use crate::heartbeat::Beat;
use std::collections::{HashMap, HashSet};

/// A window count that stays short this long counts against the browser. Web
/// Guard beats as soon as one of its windows opens, so only a window it can't
/// see stays unaccounted for; a tab being dragged out is gone well within this.
pub const WINDOW_GRACE_MS: u64 = 5_000;

/// At a session's start, how long a browser that checked in lately waits for
/// its next check-in before it's warned, and how lately "lately" is.
pub const START_GRACE_MS: u64 = 5_000;
pub const RECENT_CHECK_IN_MS: u64 = 120_000;

/// A session that just started (`session_age_ms` under START_GRACE_MS), and
/// every instance with a window but no fresh check-in did check in for this
/// account within RECENT_CHECK_IN_MS: its Web Guard is there and about to
/// check in again, so hold the warning. An instance that never checked in
/// gets nothing and is warned on the first tick.
pub fn start_grace(unchecked: &[Instance], beats: &[Beat], uid: Option<&str>, now: u64, session_age_ms: u64) -> bool {
    if session_age_ms >= START_GRACE_MS {
        return false;
    }
    let windowed: Vec<&Instance> = unchecked.iter().filter(|i| i.windows > 0).collect();
    !windowed.is_empty()
        && windowed.iter().all(|i| {
            beats.iter().any(|b| b.root == i.root && b.counts_for(uid) && now.saturating_sub(b.at) < RECENT_CHECK_IN_MS)
        })
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Gap {
    /// An instance with no fresh beat for this account.
    NoBeat,
    /// Web Guard's site access is cut to some sites or "on click".
    SiteAccess,
    /// More windows than Web Guard can see, and its Web Guard isn't allowed
    /// in Incognito: an Incognito window is the likely one. Web Guard not
    /// allowed in Incognito with no Incognito window open is no gap at all.
    UnseenIncognito,
    /// Web Guard was told this session is live and still says it isn't blocking.
    NotLocked,
    /// More windows than Web Guard can see.
    UnseenWindows,
    /// More windows than Web Guard can see, and a check-in is from Web Guard
    /// before 1.3.1, which can't say how many windows it sees.
    OldWebGuard,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Instance {
    pub root: u32,
    /// Windows counted the way Web Guard counts (attest::counts_as_browser_window).
    pub windows: u32,
    /// It has something on screen: any visible top-level window, whatever its
    /// class, cloaked (another virtual desktop) or always on top included. Only
    /// an instance with nothing shown is let off for having no check-in.
    pub shown: bool,
}

#[cfg(test)]
impl Instance {
    /// Shown when it has a counted window. The runner builds instances in assess, from what Windows shows.
    pub fn new(root: u32, windows: u32) -> Instance {
        Instance { root, windows, shown: windows > 0 }
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Verdict {
    /// The oldest of each instance's newest counting beat, when every instance has one.
    pub at: Option<u64>,
    pub gap: Option<Gap>,
}

/// The verdict for one browser.
pub fn brand(instances: &[Instance], beats: &[Beat], uid: Option<&str>, now: u64, fresh_ms: u64) -> Verdict {
    if instances.is_empty() {
        return Verdict { at: None, gap: Some(Gap::NoBeat) };
    }
    let mut oldest: Option<u64> = None;
    let mut gap = None;
    for inst in instances {
        let fresh: Vec<&Beat> = beats
            .iter()
            .filter(|b| b.root == inst.root && b.counts_for(uid) && now.saturating_sub(b.at) < fresh_ms)
            .collect();
        let Some(newest) = fresh.iter().map(|b| b.at).max() else {
            // Nothing on screen at all (a background instance, Edge's startup
            // boost): not a gap until it shows something (Grace::hold_new_windows).
            // Zero *counted* windows isn't enough: Firefox's windows, and an
            // always-on-top or cloaked window, are never counted but are browsable.
            if !inst.shown {
                continue;
            }
            return Verdict { at: None, gap: Some(Gap::NoBeat) };
        };
        oldest = Some(oldest.map_or(newest, |o: u64| o.min(newest)));
        if fresh.iter().any(|b| b.host_access == Some(false)) {
            return_first(&mut gap, Gap::SiteAccess);
        }
        // Told about the session by the reply to its last beat, and still not
        // blocking: it can't be relied on (1.3.1 locks as soon as it's told).
        if fresh.iter().any(|b| b.told_active && b.locked == Some(false)) {
            return_first(&mut gap, Gap::NotLocked);
        }
        // Web Guard before 1.3.1 doesn't count windows. Its check-in covers its
        // own share only, taken as one window: it no longer waves through every
        // window of its instance (a second profile without Web Guard beside it).
        let old = fresh.iter().filter(|b| b.windows.is_none()).count() as u32;
        let seen: u32 = fresh.iter().filter_map(|b| b.windows).sum::<u32>() + old;
        if inst.windows > seen {
            let unseen = if old > 0 {
                Gap::OldWebGuard
            } else if fresh.iter().any(|b| !b.incognito_allowed) {
                // Not allowed in Incognito: Web Guard's count leaves Incognito
                // windows out, so an open one shows up here.
                Gap::UnseenIncognito
            } else {
                Gap::UnseenWindows
            };
            return_first(&mut gap, unseen);
        }
    }
    Verdict { at: oldest, gap }
}

/// What a lockdown log line says about one browser: counts only, never which
/// profile or account a check-in came from.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Detail {
    pub instances: u32,
    /// Windows Windows shows for the browser, all instances together.
    pub windows: u32,
    /// Windows its fresh check-ins for this account say they see.
    pub windows_seen: u32,
    /// Fresh check-ins for this account.
    pub fresh: u32,
    /// Check-ins for this account that are no longer fresh.
    pub stale: u32,
    /// Fresh check-ins from Web Guard signed out or on another account.
    pub other_account: u32,
    /// Fresh check-ins for this account from Web Guard before 1.3.1 (no window count).
    pub old_copies: u32,
    /// How old the oldest instance's newest counting check-in is, when every instance has one.
    pub oldest_age_ms: Option<u64>,
}

pub fn detail(instances: &[Instance], beats: &[Beat], uid: Option<&str>, now: u64, fresh_ms: u64) -> Detail {
    let mut d = Detail { instances: instances.len() as u32, ..Detail::default() };
    let mut oldest: Option<u64> = None;
    let mut every_instance_has_one = !instances.is_empty();
    for inst in instances {
        d.windows += inst.windows;
        let is_fresh = |b: &Beat| now.saturating_sub(b.at) < fresh_ms;
        let mine: Vec<&Beat> = beats.iter().filter(|b| b.root == inst.root).collect();
        let counting: Vec<&Beat> = mine.iter().copied().filter(|b| is_fresh(b) && b.counts_for(uid)).collect();
        d.fresh += counting.len() as u32;
        d.stale += mine.iter().filter(|b| !is_fresh(b) && b.counts_for(uid)).count() as u32;
        d.other_account += mine.iter().filter(|b| is_fresh(b) && !b.counts_for(uid)).count() as u32;
        d.old_copies += counting.iter().filter(|b| b.windows.is_none()).count() as u32;
        d.windows_seen += counting.iter().filter_map(|b| b.windows).sum::<u32>();
        match counting.iter().map(|b| b.at).max() {
            Some(newest) => {
                let age = now.saturating_sub(newest);
                oldest = Some(oldest.map_or(age, |o: u64| o.max(age)));
            }
            None => every_instance_has_one = false,
        }
    }
    d.oldest_age_ms = if every_instance_has_one { oldest } else { None };
    d
}

/// One browser as lockdown sees it: the verdict and its counts.
#[derive(Debug, Clone, PartialEq)]
pub struct Assessment {
    pub verdict: Verdict,
    pub detail: Detail,
    /// Instances with no fresh check-in for this account, windows or not.
    pub unchecked: Vec<Instance>,
}

/// Instances with no fresh check-in for this account.
pub fn unchecked(instances: &[Instance], beats: &[Beat], uid: Option<&str>, now: u64, fresh_ms: u64) -> Vec<Instance> {
    instances
        .iter()
        .filter(|i| !beats.iter().any(|b| b.root == i.root && b.counts_for(uid) && now.saturating_sub(b.at) < fresh_ms))
        .copied()
        .collect()
}

/// Whether the runner holds this browser's warning on this tick: nothing on
/// screen to cover (every instance shows nothing, none checked in); a window
/// just shown by an instance that showed nothing; or the session's first 5 s
/// for an instance that checked in lately. The lockdown runner calls this, and
/// so do the tests, so they exercise what ships.
pub fn runner_holds(grace: &mut Grace, browser: &'static str, a: &Assessment, beats: &[Beat], uid: Option<&str>, now: u64, session_age_ms: u64) -> bool {
    let nothing_to_cover = a.verdict.gap.is_none() && a.verdict.at.is_none();
    let starting = start_grace(&a.unchecked, beats, uid, now, session_age_ms);
    // hold_new_windows runs every tick, even when another reason holds: it tracks what each instance showed.
    grace.hold_new_windows(browser, &a.unchecked, now) || nothing_to_cover || starting
}

/// The Start dialog's answer for a browser: whether the runner, with its grace
/// over, would leave it open.
pub fn dialog_says_stays_open(a: &Assessment) -> bool {
    a.verdict.gap.is_none()
}

/// The one per-instance check, used by the lockdown runner and by the Start
/// dialog (lockdown_status), so the dialog names every browser a session
/// would close. `instances` is attest::instances, `windows` is
/// attest::chromium_windows_by_pid, `visible` the processes with any visible
/// top-level window (pids_with_windows in lib.rs).
pub fn assess(
    browser: &str,
    instances: &HashMap<&'static str, Vec<u32>>,
    windows: &HashMap<u32, u32>,
    visible: &HashSet<u32>,
    beats: &[Beat],
    uid: Option<&str>,
    now: u64,
) -> Assessment {
    // A browser that can't run Web Guard can never check in, so it's never let
    // off for showing nothing: 1.3.1 closed it, and so does this.
    let can_check_in = crate::browsers::takes_web_guard(browser);
    let inst: Vec<Instance> = instances
        .get(browser)
        .map(|roots| {
            roots
                .iter()
                .map(|r| {
                    let counted = windows.get(r).copied().unwrap_or(0);
                    Instance { root: *r, windows: counted, shown: counted > 0 || visible.contains(r) || !can_check_in }
                })
                .collect()
        })
        .unwrap_or_default();
    let fresh_ms = crate::heartbeat::FRESH_MS;
    Assessment {
        verdict: brand(&inst, beats, uid, now, fresh_ms),
        detail: detail(&inst, beats, uid, now, fresh_ms),
        unchecked: unchecked(&inst, beats, uid, now, fresh_ms),
    }
}

/// Keeps the first gap found: the one that says most about what to fix.
fn return_first(gap: &mut Option<Gap>, g: Gap) {
    if gap.is_none() {
        *gap = Some(g);
    }
}

/// Holds an unseen-window or not-locked gap back for WINDOW_GRACE_MS before it counts.
#[derive(Default)]
pub struct Grace {
    since: HashMap<&'static str, u64>,
    /// Unchecked instances last seen with no window.
    windowless: std::collections::HashSet<(&'static str, u32)>,
    /// When an unchecked instance seen windowless showed its first window.
    shown_at: HashMap<(&'static str, u32), u64>,
}

impl Grace {
    /// The browser's latest beat time as lockdown should see it: None means
    /// not covered right now.
    pub fn last_beat(&mut self, browser: &'static str, v: Verdict, now: u64) -> Option<u64> {
        match v.gap {
            None => {
                self.since.remove(browser);
                v.at
            }
            // NotLocked too: a check-in sent just before Web Guard acted on the
            // reply that told it about the session clears with the next one.
            Some(Gap::UnseenWindows) | Some(Gap::UnseenIncognito) | Some(Gap::OldWebGuard) | Some(Gap::NotLocked) => {
                let since = *self.since.entry(browser).or_insert(now);
                if now.saturating_sub(since) < WINDOW_GRACE_MS { v.at } else { None }
            }
            Some(_) => {
                self.since.remove(browser);
                None
            }
        }
    }

    /// An instance seen with no window and no check-in that now shows one
    /// gets WINDOW_GRACE_MS for Web Guard to check in before it counts. True
    /// while every unchecked instance with a window is inside that grace. One
    /// with windows the first time it's seen (a session's first tick) has
    /// none: it warns straight away.
    pub fn hold_new_windows(&mut self, browser: &'static str, unchecked: &[Instance], now: u64) -> bool {
        self.windowless.retain(|(b, r)| *b != browser || unchecked.iter().any(|i| i.root == *r));
        self.shown_at.retain(|(b, r), _| *b != browser || unchecked.iter().any(|i| i.root == *r));
        let mut windowed = 0;
        let mut all_held = true;
        for inst in unchecked {
            let key = (browser, inst.root);
            if !inst.shown {
                self.windowless.insert(key);
                self.shown_at.remove(&key);
                continue;
            }
            windowed += 1;
            if self.windowless.remove(&key) {
                self.shown_at.insert(key, now);
            }
            let held = self.shown_at.get(&key).is_some_and(|t| now.saturating_sub(*t) < WINDOW_GRACE_MS);
            all_held &= held;
        }
        windowed > 0 && all_held
    }

    pub fn reset(&mut self) {
        self.since.clear();
        self.windowless.clear();
        self.shown_at.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const FRESH: u64 = crate::heartbeat::FRESH_MS;

    fn beat(root: u32, at: u64, uid: &str, profile: Option<&str>, windows: Option<u32>) -> Beat {
        Beat {
            at,
            incognito_allowed: true,
            uid: Some(uid.into()),
            root,
            profile: profile.map(str::to_string),
            windows,
            locked: Some(true),
            host_access: Some(true),
            told_active: true,
            replied_active: true,
        }
    }

    #[test]
    fn one_instance_with_a_beat_that_sees_every_window_is_covered() {
        let v = brand(&[Instance::new(10, 2)], &[beat(10, 1_000, "u1", Some("p1"), Some(2))], Some("u1"), 2_000, FRESH);
        assert_eq!(v, Verdict { at: Some(1_000), gap: None });
    }

    #[test]
    fn a_second_user_data_dir_without_web_guard_is_not_covered() {
        let instances = [Instance::new(10, 1), Instance::new(20, 1)];
        let v = brand(&instances, &[beat(10, 1_000, "u1", Some("p1"), Some(1))], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::NoBeat));
        assert_eq!(v.at, None);
    }

    #[test]
    fn a_guest_or_second_profile_window_is_a_window_no_beat_counts() {
        // Default profile beats for 1 window; Windows shows 2 (the Guest window).
        let v = brand(&[Instance::new(10, 2)], &[beat(10, 1_000, "u1", Some("p1"), Some(1))], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::UnseenWindows));
    }

    #[test]
    fn two_profiles_both_running_web_guard_on_this_account_are_covered() {
        let beats = [beat(10, 1_000, "u1", Some("p1"), Some(1)), beat(10, 1_500, "u1", Some("p2"), Some(1))];
        let v = brand(&[Instance::new(10, 2)], &beats, Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, None);
    }

    #[test]
    fn a_second_profile_signed_in_to_another_account_doesnt_count() {
        let beats = [beat(10, 1_000, "u1", Some("p1"), Some(1)), beat(10, 1_000, "u2", Some("p2"), Some(1))];
        let v = brand(&[Instance::new(10, 2)], &beats, Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::UnseenWindows));
    }

    #[test]
    fn web_guard_before_1_3_1_covers_one_window_its_own_share() {
        // Alone with its one window: covered, as before.
        let v = brand(&[Instance::new(10, 1)], &[beat(10, 1_000, "u1", None, None)], Some("u1"), 2_000, FRESH);
        assert_eq!(v, Verdict { at: Some(1_000), gap: None });
        // Beside a 1.3.1 copy that sees its own 2 windows: 3 covered.
        let beats = [beat(10, 1_000, "u1", None, None), beat(10, 1_000, "u1", Some("p2"), Some(2))];
        assert_eq!(brand(&[Instance::new(10, 3)], &beats, Some("u1"), 2_000, FRESH).gap, None);
    }

    #[test]
    fn a_1_2_5_check_in_and_a_window_from_a_profile_without_web_guard_is_not_covered() {
        // It used to turn the window check off for the whole instance.
        let v = brand(&[Instance::new(10, 2)], &[beat(10, 1_000, "u1", None, None)], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::OldWebGuard));
        let mut g = Grace::default();
        assert_eq!(g.last_beat("chrome", v, 2_000), Some(1_000), "graced like any unseen window");
        assert_eq!(g.last_beat("chrome", v, 2_000 + WINDOW_GRACE_MS), None);
    }

    #[test]
    fn a_stale_beat_counts_for_nothing() {
        let v = brand(&[Instance::new(10, 1)], &[beat(10, 1_000, "u1", Some("p1"), Some(1))], Some("u1"), 1_000 + FRESH, FRESH);
        assert_eq!(v.gap, Some(Gap::NoBeat));
    }

    #[test]
    fn incognito_access_off_and_no_incognito_window_stays_open() {
        // Web Guard isn't allowed in Incognito, but only its one normal window is open.
        let mut b = beat(10, 1_000, "u1", Some("p1"), Some(1));
        b.incognito_allowed = false;
        let v = brand(&[Instance::new(10, 1)], &[b], Some("u1"), 2_000, FRESH);
        assert_eq!(v, Verdict { at: Some(1_000), gap: None });
        assert_eq!(Grace::default().last_beat("chrome", v, 2_000), Some(1_000));
    }

    #[test]
    fn incognito_access_off_and_an_incognito_window_open_is_warned_and_closed() {
        // Web Guard counts its 1 normal window (Incognito ones are left out of
        // chrome.windows.getAll when it isn't allowed there); Windows shows 2.
        let mut b = beat(10, 1_000, "u1", Some("p1"), Some(1));
        b.incognito_allowed = false;
        let v = brand(&[Instance::new(10, 2)], &[b], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::UnseenIncognito));
        let mut g = Grace::default();
        assert_eq!(g.last_beat("chrome", v, 2_000), Some(1_000), "held back for the grace");
        assert_eq!(g.last_beat("chrome", v, 2_000 + WINDOW_GRACE_MS), None, "then uncovered: warned, then closed");
    }

    #[test]
    fn incognito_access_on_and_an_incognito_window_open_stays_open() {
        // Allowed in Incognito, Web Guard's count includes the Incognito window.
        let v = brand(&[Instance::new(10, 2)], &[beat(10, 1_000, "u1", Some("p1"), Some(2))], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, None);
    }

    #[test]
    fn web_guard_with_site_access_cut_leaves_the_browser_uncovered() {
        let mut b = beat(10, 1_000, "u1", Some("p1"), Some(1));
        b.host_access = Some(false);
        let v = brand(&[Instance::new(10, 1)], &[b], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::SiteAccess));
    }

    #[test]
    fn web_guard_told_of_the_session_but_not_blocking_leaves_it_uncovered() {
        let mut b = beat(10, 1_000, "u1", Some("p1"), Some(1));
        b.locked = Some(false);
        let v = brand(&[Instance::new(10, 1)], &[b.clone()], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::NotLocked));
        // The first beat of a session, sent before Web Guard was told: fine.
        b.told_active = false;
        let v = brand(&[Instance::new(10, 1)], &[b], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, None);
    }

    #[test]
    fn an_unseen_window_counts_only_after_the_grace() {
        let mut g = Grace::default();
        let short = Verdict { at: Some(1_000), gap: Some(Gap::UnseenWindows) };
        assert_eq!(g.last_beat("chrome", short, 2_000), Some(1_000));
        assert_eq!(g.last_beat("chrome", short, 2_000 + WINDOW_GRACE_MS - 1), Some(1_000));
        assert_eq!(g.last_beat("chrome", short, 2_000 + WINDOW_GRACE_MS), None);
        // Seen again: the grace starts over next time.
        let ok = Verdict { at: Some(9_000), gap: None };
        assert_eq!(g.last_beat("chrome", ok, 9_000), Some(9_000));
        assert_eq!(g.last_beat("chrome", short, 10_000), Some(1_000));
    }

    #[test]
    fn the_detail_counts_check_ins_and_windows_without_naming_anything() {
        let beats = [
            beat(10, 99_000, "u1", Some("p1"), Some(1)),
            beat(10, 50_000, "u1", Some("p2"), Some(1)), // stale
            beat(10, 99_500, "u2", Some("p3"), Some(1)), // another account
            beat(20, 99_800, "u1", None, None),          // a pre-1.3.1 copy in a second instance
        ];
        let now = 100_000;
        let d = detail(&[Instance::new(10, 3), Instance::new(20, 1)], &beats, Some("u1"), now, FRESH);
        assert_eq!(
            d,
            Detail { instances: 2, windows: 4, windows_seen: 1, fresh: 2, stale: 1, other_account: 1, old_copies: 1, oldest_age_ms: Some(1_000) }
        );
        // An instance with no counting check-in: no age.
        let d = detail(&[Instance::new(10, 1), Instance::new(30, 1)], &beats, Some("u1"), now, FRESH);
        assert_eq!(d.oldest_age_ms, None);
    }

    #[test]
    fn the_start_dialog_names_chrome_when_a_second_profile_has_a_window_web_guard_cant_see() {
        // The 3 Dec case: Default's Web Guard checks in seeing 1 window; Windows
        // shows 2 (the other profile's). Any fresh check-in used to count as
        // "protected", so the dialog said nothing and Chrome closed at the start.
        let instances = HashMap::from([("chrome", vec![10u32])]);
        let windows = HashMap::from([(10u32, 2u32)]);
        let beats = [beat(10, 1_000, "u1", Some("p1"), Some(1))];
        let a = assess("chrome", &instances, &windows, &HashSet::new(), &beats, Some("u1"), 2_000);
        assert_eq!(a.verdict.gap, Some(Gap::UnseenWindows));
        let covered = |b: &str| assess(b, &instances, &windows, &HashSet::new(), &beats, Some("u1"), 2_000).verdict.gap.is_none();
        assert_eq!(crate::lockdown::closable(&["chrome"], &covered), vec!["chrome"]);
        // Both windows seen: not named.
        let both = [beat(10, 1_000, "u1", Some("p1"), Some(1)), beat(10, 1_000, "u1", Some("p2"), Some(1))];
        let covered = |b: &str| assess(b, &instances, &windows, &HashSet::new(), &both, Some("u1"), 2_000).verdict.gap.is_none();
        assert!(crate::lockdown::closable(&["chrome"], &covered).is_empty());
    }

    #[test]
    fn the_start_dialog_says_closes_exactly_when_the_runner_closes() {
        // Review finding: the old test compared assess with brand, which assess
        // calls. This one runs the runner's own path (assess, runner_holds,
        // Grace, Tracker) for 40 s and asks the dialog's question
        // (dialog_says_stays_open) at the start, for the same unchanging state.
        let start = 1_000_000u64;
        let fresh = |root: u32, profile: &'static str, seen: u32| move |now: u64| beat(root, now - 1_000, "u1", Some(profile), Some(seen));
        type Beats = Box<dyn Fn(u64) -> Vec<Beat>>;
        let cases: Vec<(&str, &'static str, Vec<(u32, u32, bool)>, Beats)> = vec![
            ("covered", "chrome", vec![(10, 1, true)], Box::new(move |n| vec![fresh(10, "p1", 1)(n)])),
            ("a window Web Guard can't see", "chrome", vec![(10, 2, true)], Box::new(move |n| vec![fresh(10, "p1", 1)(n)])),
            ("a second copy with no check-in", "chrome", vec![(10, 1, true), (20, 1, true)], Box::new(move |n| vec![fresh(10, "p1", 1)(n)])),
            ("a second copy whose window isn't counted", "chrome", vec![(10, 1, true), (20, 0, true)], Box::new(move |n| vec![fresh(10, "p1", 1)(n)])),
            ("a background copy with nothing on screen", "edge", vec![(10, 1, true), (20, 0, false)], Box::new(move |n| vec![fresh(10, "p1", 1)(n)])),
            ("only a background copy, nothing on screen", "edge", vec![(20, 0, false)], Box::new(|_| vec![])),
            ("never checked in", "chrome", vec![(10, 1, true)], Box::new(|_| vec![])),
            ("checked in 60 s before and never again", "chrome", vec![(10, 1, true)], Box::new(move |_| vec![beat(10, start - 60_000, "u1", Some("p1"), Some(1))])),
            ("another account", "chrome", vec![(10, 1, true)], Box::new(move |n| vec![beat(10, n - 1_000, "u2", Some("p1"), Some(1))])),
            ("an old Web Guard with two windows", "chrome", vec![(10, 2, true)], Box::new(move |n| vec![beat(10, n - 1_000, "u1", None, None)])),
            ("Firefox", "firefox", vec![(30, 0, true)], Box::new(|_| vec![])),
            ("Firefox showing nothing", "firefox", vec![(30, 0, false)], Box::new(|_| vec![])),
        ];
        for (name, browser, inst, beats_at) in &cases {
            let instances = HashMap::from([(*browser, inst.iter().map(|i| i.0).collect::<Vec<u32>>())]);
            let wins: HashMap<u32, u32> = inst.iter().map(|i| (i.0, i.1)).collect();
            let visible: HashSet<u32> = inst.iter().filter(|i| i.2).map(|i| i.0).collect();
            let stays = dialog_says_stays_open(&assess(browser, &instances, &wins, &visible, &beats_at(start), Some("u1"), start));
            let warned = session_of(browser, inst, beats_at.as_ref(), start, start + 40_000)
                .iter()
                .any(|(_, a)| matches!(a, crate::lockdown::Action::Warn { .. }));
            assert_eq!(!stays, warned, "{name}: the dialog says {} but the runner {}", if stays { "it stays open" } else { "it closes" }, if warned { "warns" } else { "doesn't" });
        }
    }

    #[test]
    fn a_windowless_instance_with_no_check_in_is_not_a_gap() {
        // Covered instance plus a background one with no window and no Web Guard.
        let beats = [beat(10, 1_000, "u1", Some("p1"), Some(1))];
        let v = brand(&[Instance::new(10, 1), Instance::new(20, 0)], &beats, Some("u1"), 2_000, FRESH);
        assert_eq!(v, Verdict { at: Some(1_000), gap: None });
        // Alone (Edge's startup boost): nothing to cover, and no beat time.
        let v = brand(&[Instance::new(20, 0)], &[], Some("u1"), 2_000, FRESH);
        assert_eq!(v, Verdict { at: None, gap: None });
        // With a window it is a gap.
        let v = brand(&[Instance::new(20, 1)], &[], Some("u1"), 2_000, FRESH);
        assert_eq!(v.gap, Some(Gap::NoBeat));
    }

    #[test]
    fn firefox_is_closed_though_its_windows_are_never_counted() {
        // Review finding: Firefox's windows are MozillaWindowClass, so it counts 0
        // windows; it was let off as "windowless" and never warned or closed.
        let instances = HashMap::from([("firefox", vec![30u32])]);
        let none = HashMap::new();
        let shown = HashSet::from([30u32]);
        assert_eq!(assess("firefox", &instances, &none, &shown, &[], Some("u1"), 2_000).verdict.gap, Some(Gap::NoBeat));
        // Even with nothing visible: it can never check in, so it is never let off.
        assert_eq!(assess("firefox", &instances, &none, &HashSet::new(), &[], Some("u1"), 2_000).verdict.gap, Some(Gap::NoBeat));
        assert_eq!(assess("opera", &HashMap::from([("opera", vec![31u32])]), &none, &HashSet::new(), &[], None, 2_000).verdict.gap, Some(Gap::NoBeat));
    }

    #[test]
    fn a_second_chrome_copy_with_only_an_uncounted_window_is_still_closed() {
        // Review finding: copy B (own folder, no Web Guard) whose only window is
        // always on top or on another virtual desktop counts 0 windows; beside a
        // covered copy A it was skipped and stayed open.
        let instances = HashMap::from([("chrome", vec![10u32, 20])]);
        let counted = HashMap::from([(10u32, 1u32)]); // B's window isn't counted
        let visible = HashSet::from([10u32, 20]);
        let beats = [beat(10, 1_000, "u1", Some("p1"), Some(1))];
        let a = assess("chrome", &instances, &counted, &visible, &beats, Some("u1"), 2_000);
        assert_eq!(a.verdict.gap, Some(Gap::NoBeat));
        // And it isn't held as "a window just shown by a windowless copy": it was shown from the start.
        assert!(!Grace::default().hold_new_windows("chrome", &a.unchecked, 2_000));
        // Edge's startup boost (nothing visible at all) is still let off.
        let edge = HashMap::from([("edge", vec![40u32])]);
        let v = assess("edge", &edge, &HashMap::new(), &HashSet::new(), &[], Some("u1"), 2_000).verdict;
        assert_eq!(v, Verdict { at: None, gap: None });
    }

    #[test]
    fn a_window_from_a_windowless_instance_gets_5_s_for_web_guard_to_check_in() {
        let mut g = Grace::default();
        let hidden = [Instance::new(20, 0)];
        let shown = [Instance::new(20, 1)];
        assert!(!g.hold_new_windows("edge", &hidden, 1_000), "nothing to hold: no window");
        assert!(g.hold_new_windows("edge", &shown, 2_000), "first window: held");
        assert!(g.hold_new_windows("edge", &shown, 2_000 + WINDOW_GRACE_MS - 1));
        assert!(!g.hold_new_windows("edge", &shown, 2_000 + WINDOW_GRACE_MS), "then it counts");
        // Checked in meanwhile: forgotten, so a later window from it isn't held by old state.
        assert!(!g.hold_new_windows("edge", &[], 9_000));
        assert!(!g.hold_new_windows("edge", &shown, 10_000), "not seen windowless since: no grace");
    }

    #[test]
    fn an_instance_with_windows_from_the_first_look_is_not_held() {
        let mut g = Grace::default();
        assert!(!g.hold_new_windows("chrome", &[Instance::new(30, 2)], 1_000));
        // Two unchecked instances: held only while both are inside the grace.
        let mut g = Grace::default();
        g.hold_new_windows("chrome", &[Instance::new(30, 0)], 1_000);
        assert!(!g.hold_new_windows("chrome", &[Instance::new(30, 1), Instance::new(40, 1)], 2_000));
        g.reset();
        assert!(!g.hold_new_windows("chrome", &[Instance::new(30, 1)], 3_000), "reset forgets");
    }

    #[test]
    fn a_browser_that_checked_in_lately_waits_up_to_5_s_at_the_start() {
        let open = [Instance::new(10, 1)];
        let old = [beat(10, 1_000_000 - 50_000, "u1", Some("p1"), Some(1))]; // 50 s: stale, but recent
        assert!(start_grace(&open, &old, Some("u1"), 1_000_000, 0));
        assert!(start_grace(&open, &old, Some("u1"), 1_004_999, 4_999));
        assert!(!start_grace(&open, &old, Some("u1"), 1_005_000, 5_000), "5 s at most");
        let ancient = [beat(10, 1_000_000 - RECENT_CHECK_IN_MS, "u1", Some("p1"), Some(1))];
        assert!(!start_grace(&open, &ancient, Some("u1"), 1_000_000, 0), "not within 120 s");
        let other = [beat(10, 999_000, "u2", Some("p1"), Some(1))];
        assert!(!start_grace(&open, &other, Some("u1"), 1_000_000, 0), "another account's check-in doesn't count");
        assert!(!start_grace(&open, &[], Some("u1"), 1_000_000, 0), "never checked in");
    }

    /// The runner's tick for one Chrome instance (root 10) with `windows` counted windows.
    fn session(beats_at: &dyn Fn(u64) -> Vec<Beat>, windows: u32, from: u64, to: u64) -> Vec<(u64, crate::lockdown::Action)> {
        session_of("chrome", &[(10, windows, windows > 0)], beats_at, from, to)
    }

    /// The runner's tick for one browser, from coverage to the tracker, through
    /// the same assess / runner_holds / last_beat the runner calls. Each instance
    /// is (root, counted windows, has a visible window).
    fn session_of(
        browser: &'static str,
        inst: &[(u32, u32, bool)],
        beats_at: &dyn Fn(u64) -> Vec<Beat>,
        from: u64,
        to: u64,
    ) -> Vec<(u64, crate::lockdown::Action)> {
        use crate::lockdown::{Tick, Tracker};
        let mut t = Tracker::default();
        let mut g = Grace::default();
        let mut out = Vec::new();
        let instances = HashMap::from([(browser, inst.iter().map(|i| i.0).collect::<Vec<u32>>())]);
        let wins: HashMap<u32, u32> = inst.iter().map(|i| (i.0, i.1)).collect();
        let visible: HashSet<u32> = inst.iter().filter(|i| i.2).map(|i| i.0).collect();
        let running = [browser];
        let mut now = from;
        while now <= to {
            let beats = beats_at(now);
            let a = assess(browser, &instances, &wins, &visible, &beats, Some("u1"), now);
            let held = runner_holds(&mut g, browser, &a, &beats, Some("u1"), now, now - from);
            let last = g.last_beat(browser, a.verdict, now);
            let tick = Tick {
                now,
                lockdown: true,
                blocks_sites: true,
                online: true,
                running: &running,
                last_beat: &|_| last,
                held: &|_| held,
                fresh_ms: FRESH,
            };
            out.extend(t.tick(&tick).into_iter().map(|x| (now, x)));
            now += 1_000;
        }
        out
    }

    #[test]
    fn open_at_the_start_with_a_stale_check_in_that_arrives_at_3_s_is_not_warned() {
        let start = 1_000_000;
        // Last check-in 50 s before the start (stale), the next one 3 s in.
        let beats = |now: u64| {
            let at = if now >= start + 3_000 { start + 3_000 } else { start - 50_000 };
            vec![beat(10, at, "u1", Some("p1"), Some(1))]
        };
        assert!(session(&beats, 1, start, start + 30_000).is_empty());
    }

    #[test]
    fn an_instance_that_never_checked_in_still_warns_on_the_first_tick() {
        let got = session(&|_| vec![], 1, 1_000_000, 1_012_000);
        assert_eq!(got[0], (1_000_000, crate::lockdown::Action::Warn { browser: "chrome", lost_web_guard: false }));
        assert!(got.iter().any(|(_, a)| matches!(a, crate::lockdown::Action::ForceClose { .. })));
    }

    #[test]
    fn a_second_profiles_check_in_2_s_past_fresh_is_covered_by_the_window_grace() {
        // The copy checks in (profile 1 is fresh), so this is the 5 s window
        // grace at work, not the start grace.
        let start = 1_000_000;
        // Profile 1 fresh; profile 2's last check-in went stale 2 s before the
        // start and its next one comes 3 s in. Windows shows both windows.
        let beats = |now: u64| {
            let p2 = if now >= start + 3_000 { start + 3_000 } else { start - FRESH - 2_000 };
            vec![beat(10, now - 1_000, "u1", Some("p1"), Some(1)), beat(10, p2, "u1", Some("p2"), Some(1))]
        };
        let got = session(&beats, 2, start, start + 15_000);
        assert!(got.is_empty(), "{got:?}");
    }

    #[test]
    fn not_locked_gets_the_same_5_s_grace() {
        let mut g = Grace::default();
        let v = Verdict { at: Some(1_000), gap: Some(Gap::NotLocked) };
        assert_eq!(g.last_beat("brave", v, 2_000), Some(1_000));
        assert_eq!(g.last_beat("brave", v, 2_000 + WINDOW_GRACE_MS - 1), Some(1_000));
        assert_eq!(g.last_beat("brave", v, 2_000 + WINDOW_GRACE_MS), None, "still not blocking after 5 s: counts");
    }

    #[test]
    fn a_not_locked_check_in_that_clears_within_5_s_is_never_warned() {
        let start = 1_000_000;
        // Told about the session, reports not blocking for 3 s, then blocking.
        let beats = |now: u64| {
            let mut b = beat(10, now - 500, "u1", Some("p1"), Some(1));
            b.locked = Some(now >= start + 3_000);
            vec![b]
        };
        assert!(session(&beats, 1, start, start + 20_000).is_empty());
        // Never blocking: warned once the grace runs out, then closed.
        let never = |now: u64| {
            let mut b = beat(10, now - 500, "u1", Some("p1"), Some(1));
            b.locked = Some(false);
            vec![b]
        };
        let got = session(&never, 1, start, start + 20_000);
        assert_eq!(got[0], (start + WINDOW_GRACE_MS, crate::lockdown::Action::Warn { browser: "chrome", lost_web_guard: true }));
    }

    #[test]
    fn no_beat_is_never_held_back() {
        let mut g = Grace::default();
        assert_eq!(g.last_beat("edge", Verdict { at: None, gap: Some(Gap::NoBeat) }, 1_000), None);
    }
}
