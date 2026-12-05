//! Browser lockdown: what happens to each known browser during a session.
//!
//! Pure, and driven by the clock it's handed, so the rules can be tested without a
//! browser. Side effects live in lockdown_runner in lib.rs. Runs on its own 1 s
//! tick, because the 2 s kill loop is too coarse for "force after 2 s".

use crate::browsers::KNOWN;
use std::collections::HashMap;

pub const WARN_MS: u64 = 10_000;
pub const FORCE_AFTER_MS: u64 = 2_000;
/// A relaunch gets this long to prove itself, then WM_CLOSE and FORCE_AFTER_MS:
/// gone about 5 s after it appeared.
pub const RELAUNCH_GRACE_MS: u64 = 3_000;
/// The clock jumped this far between ticks: the PC was asleep.
pub const WAKE_GAP_MS: u64 = 30_000;
/// A browser just opened gets this long to beat before any warning: the extension
/// beats as it starts, and a warning for a browser that's about to prove itself
/// would be a false alarm.
pub const STARTING_GRACE_MS: u64 = 5_000;

#[derive(Debug, Clone, PartialEq)]
pub enum Action {
    Warn {
        browser: &'static str,
        /// It had a working Web Guard this session and lost it.
        lost_web_guard: bool,
    },
    SoftClose { browser: &'static str },
    ForceClose { browser: &'static str },
    /// It went away by itself after WM_CLOSE, before the force.
    Exited { browser: &'static str },
    /// Warned, then covered before the close: the warning is over.
    Cleared { browser: &'static str },
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Phase {
    /// Nothing is happening to it: not running, or allowed.
    Clear,
    /// Appeared during the session, with no beat yet.
    Starting { warn_at: u64 },
    Warned { close_at: u64 },
    Closing { force_at: u64 },
    /// Closed this session. `relaunched_at` once it's back.
    Closed { relaunched_at: Option<u64> },
}

#[derive(Debug, Clone)]
struct Entry {
    phase: Phase,
    /// Has had a fresh beat at some point this session.
    had_beat: bool,
    /// Lost Web Guard mid-session and was closed: stays closed until it ends,
    /// whatever it says afterwards.
    banned: bool,
    was_running: bool,
}

/// What the rest of the app knows, for one tick.
/// What the Start dialog would name: open now, with windows, and no beat. A hidden
/// background browser (Edge's startup boost) isn't worth stopping anyone for.
pub fn closable(with_windows: &[&'static str], is_fresh: &dyn Fn(&str) -> bool) -> Vec<&'static str> {
    KNOWN
        .iter()
        .map(|b| b.id)
        .filter(|id| with_windows.contains(id) && !is_fresh(id))
        .collect()
}

/**
 * Whether this session closes browsers without a live Web Guard: when it blocks
 * sites (1.3.0) or the operator chose lockdown, as long as heartbeats can arrive.
 * With the heartbeat port shut no browser can prove itself, so closing any would
 * close Web Guard browsers too. In 1.3.0 every site-blocking start passes
 * "chosen", so an exception for it would close them all after a restart that
 * couldn't open the port: the session falls back to apps-only instead, and
 * `falls_back_to_apps_only` says when to tell the operator.
 */
pub fn lockdown_applies(chosen: bool, blocks_sites: bool, listening: bool) -> bool {
    listening && (chosen || blocks_sites)
}

/// A session that would close browsers, but can't because no beat can arrive.
pub fn falls_back_to_apps_only(chosen: bool, blocks_sites: bool, listening: bool) -> bool {
    !listening && (chosen || blocks_sites)
}

pub struct Tick<'a> {
    pub now: u64,
    /// The operator chose to close browsers without a heartbeat.
    pub lockdown: bool,
    /// This session blocks websites, so losing Web Guard matters.
    pub blocks_sites: bool,
    pub online: bool,
    /// Ids of the known browsers running right now.
    pub running: &'a [&'static str],
    /// The browser's latest beat counting for this session's account, if any:
    /// None when coverage.rs finds it isn't fully covered.
    pub last_beat: &'a dyn Fn(&str) -> Option<u64>,
    /// Not covered, but not to be warned about yet: nothing on screen to cover,
    /// or a grace that hasn't run out (coverage::Grace). Only keeps a browser
    /// from being warned; it never ends a warning or a close.
    pub held: &'a dyn Fn(&str) -> bool,
    pub fresh_ms: u64,
}

#[derive(Default)]
pub struct Tracker {
    entries: HashMap<&'static str, Entry>,
    last_tick: Option<u64>,
    /// After waking, browsers haven't had a chance to beat: don't call that stale.
    wake_grace_until: u64,
}

impl Tracker {
    /// A new session starts clean.
    pub fn reset(&mut self) {
        self.entries.clear();
        self.last_tick = None;
        self.wake_grace_until = 0;
    }

    pub fn tick(&mut self, t: &Tick) -> Vec<Action> {
        let first_tick = self.last_tick.is_none();
        let woke = self.last_tick.is_some_and(|prev| t.now.saturating_sub(prev) >= WAKE_GAP_MS);
        self.last_tick = Some(t.now);
        if woke {
            self.wake_grace_until = t.now + t.fresh_ms;
        }
        let mut actions = Vec::new();
        for browser in KNOWN {
            let entry = self.entries.entry(browser.id).or_insert(Entry { phase: Phase::Clear, had_beat: false, banned: false, was_running: false });
            // Nobody read a warning that ran out while the PC was asleep.
            if woke {
                if let Phase::Warned { .. } = entry.phase {
                    entry.phase = Phase::Warned { close_at: t.now + WARN_MS };
                }
            }
            let beat = (t.last_beat)(browser.id);
            let in_wake_grace = entry.had_beat && t.now < self.wake_grace_until;
            let beating = beat.is_some_and(|at| t.now.saturating_sub(at) < t.fresh_ms);
            if beating {
                entry.had_beat = true;
            }
            let fresh = beating || in_wake_grace;
            let held = (t.held)(browser.id);
            // Lockdown closes anything without a beat. Otherwise only a browser
            // that had Web Guard and lost it, and only online, per the decision.
            let acts = t.lockdown || (entry.had_beat && t.blocks_sites && t.online);
            let was_running = entry.was_running;
            entry.was_running = t.running.contains(&browser.id);
            if !t.running.contains(&browser.id) {
                if let Phase::Closing { .. } = entry.phase {
                    actions.push(Action::Exited { browser: browser.id });
                }
                entry.phase = match entry.phase {
                    Phase::Closing { .. } | Phase::Closed { .. } => Phase::Closed { relaunched_at: None },
                    _ => Phase::Clear,
                };
                continue;
            }
            match entry.phase {
                Phase::Clear => {
                    if !fresh && acts && !held {
                        if first_tick || was_running {
                            entry.phase = Phase::Warned { close_at: t.now + WARN_MS };
                            actions.push(Action::Warn { browser: browser.id, lost_web_guard: entry.had_beat });
                        } else {
                            entry.phase = Phase::Starting { warn_at: t.now + STARTING_GRACE_MS };
                        }
                    }
                }
                Phase::Starting { warn_at } => {
                    if fresh || !acts {
                        entry.phase = Phase::Clear;
                    } else if held {
                        // Waits; warned once the hold ends.
                    } else if t.now >= warn_at {
                        entry.phase = Phase::Warned { close_at: t.now + WARN_MS };
                        actions.push(Action::Warn { browser: browser.id, lost_web_guard: entry.had_beat });
                    }
                }
                Phase::Warned { close_at } => {
                    if fresh || !acts {
                        entry.phase = Phase::Clear;
                        if fresh {
                            actions.push(Action::Cleared { browser: browser.id });
                        }
                    } else if t.now >= close_at {
                        entry.banned = entry.had_beat;
                        entry.phase = Phase::Closing { force_at: t.now + FORCE_AFTER_MS };
                        actions.push(Action::SoftClose { browser: browser.id });
                    }
                }
                Phase::Closing { force_at } => {
                    if t.now >= force_at {
                        entry.phase = Phase::Closed { relaunched_at: None };
                        actions.push(Action::ForceClose { browser: browser.id });
                    }
                }
                Phase::Closed { relaunched_at } => {
                    let back_at = relaunched_at.unwrap_or(t.now);
                    // A beat since it came back: Web Guard is working in it now.
                    if !entry.banned && beat.is_some_and(|at| at > back_at) {
                        entry.phase = Phase::Clear;
                    } else if entry.banned || t.now.saturating_sub(back_at) >= RELAUNCH_GRACE_MS {
                        entry.phase = Phase::Closing { force_at: t.now + FORCE_AFTER_MS };
                        actions.push(Action::SoftClose { browser: browser.id });
                    } else {
                        entry.phase = Phase::Closed { relaunched_at: Some(back_at) };
                    }
                }
            }
        }
        actions
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Tick every second from `from` through `to`, with these browsers running.
    fn run(
        tracker: &mut Tracker,
        from: u64,
        to: u64,
        running: &[&'static str],
        beats: &dyn Fn(&str) -> Option<u64>,
    ) -> Vec<(u64, Action)> {
        let mut out = Vec::new();
        let mut now = from;
        while now <= to {
            let t = Tick {
                now,
                lockdown: true,
                blocks_sites: true,
                online: true,
                running,
                last_beat: beats,
                held: &|_| false,
                fresh_ms: 60_000,
            };
            for a in tracker.tick(&t) {
                out.push((now, a));
            }
            now += 1_000;
        }
        out
    }

    fn no_beats(_: &str) -> Option<u64> {
        None
    }

    #[test]
    fn a_session_that_blocks_sites_locks_down_unless_no_beat_can_arrive() {
        // (chosen, blocks sites, heartbeat port open) -> locks down
        assert!(lockdown_applies(false, true, true), "1.3.0: blocking sites is enough");
        assert!(lockdown_applies(true, true, true));
        assert!(lockdown_applies(true, false, true));
        assert!(!lockdown_applies(true, true, false), "no port: it would close Web Guard browsers too");
        assert!(!lockdown_applies(true, false, false));
        assert!(!lockdown_applies(false, true, false));
        assert!(!lockdown_applies(false, false, true), "an apps-only session leaves browsers alone");
    }

    #[test]
    fn without_the_port_a_session_that_would_lock_down_says_it_falls_back() {
        // (chosen, blocks sites, heartbeat port open)
        assert!(falls_back_to_apps_only(true, true, false), "a 1.3.0 start restored after a restart");
        assert!(falls_back_to_apps_only(false, true, false));
        assert!(!falls_back_to_apps_only(true, true, true), "listening: it locks down, nothing to say");
        assert!(!falls_back_to_apps_only(false, false, false), "apps-only by choice: nothing to say");
    }

    #[test]
    fn edge_and_opera_gx_opened_mid_session_are_warned_and_closed() {
        // v22: a session that blocks sites, nothing chosen at the start, and Edge and
        // Opera GX opened after it began, with no Web Guard beat.
        let mut t = Tracker::default();
        let mut got = Vec::new();
        for now in (0..=20_000u64).step_by(1_000) {
            let running: &[&'static str] = if now >= 3_000 { &["edge", "opera_gx"] } else { &[] };
            let tick = Tick {
                now,
                lockdown: lockdown_applies(false, true, true),
                blocks_sites: true,
                online: true,
                running,
                last_beat: &no_beats,
                held: &|_| false,
                fresh_ms: 60_000,
            };
            got.extend(t.tick(&tick).into_iter().map(|a| (now, a)));
        }
        for browser in ["edge", "opera_gx"] {
            let warned = got.iter().find(|(_, a)| *a == Action::Warn { browser, lost_web_guard: false }).map(|(at, _)| *at);
            let forced = got.iter().find(|(_, a)| *a == Action::ForceClose { browser }).map(|(at, _)| *at);
            let (warned, forced) = (warned.expect(browser), forced.expect(browser));
            assert!(warned >= 3_000 && forced > warned && forced - warned <= WARN_MS + FORCE_AFTER_MS, "{browser}: {warned} -> {forced}");
        }
    }

    #[test]
    fn under_1_2_10s_rule_those_browsers_were_left_open() {
        // The old rule: not chosen at the start means only a browser that lost Web Guard acts.
        let mut t = Tracker::default();
        let mut got = Vec::new();
        for now in (0..=20_000u64).step_by(1_000) {
            let tick = Tick {
                now,
                lockdown: false,
                blocks_sites: true,
                online: true,
                running: &["edge", "opera_gx"],
                last_beat: &no_beats,
                held: &|_| false,
                fresh_ms: 60_000,
            };
            got.extend(t.tick(&tick));
        }
        assert!(got.is_empty(), "{got:?}");
    }

    #[test]
    fn the_dialog_names_only_open_browsers_without_a_beat() {
        let fresh = |b: &str| b == "chrome";
        assert_eq!(closable(&["chrome", "firefox", "opera_gx"], &fresh), vec!["opera_gx", "firefox"]);
        assert!(closable(&["chrome"], &fresh).is_empty());
        assert!(closable(&[], &fresh).is_empty());
    }

    #[test]
    fn a_browser_with_a_fresh_beat_is_left_alone() {
        let mut t = Tracker::default();
        let beats = |b: &str| (b == "edge").then_some(0);
        assert!(run(&mut t, 1_000, 30_000, &["edge"], &beats).is_empty());
    }

    #[test]
    fn no_beat_means_warned_then_closed_and_chrome_is_not_exempt() {
        let mut t = Tracker::default();
        let got = run(&mut t, 0, 15_000, &["chrome"], &no_beats);
        assert_eq!(
            got,
            vec![
                (0, Action::Warn { browser: "chrome", lost_web_guard: false }),
                (10_000, Action::SoftClose { browser: "chrome" }),
                (12_000, Action::ForceClose { browser: "chrome" }),
            ]
        );
    }

    #[test]
    fn only_the_browser_without_a_beat_is_touched() {
        let mut t = Tracker::default();
        let beats = |b: &str| (b == "edge").then_some(0);
        let got = run(&mut t, 0, 15_000, &["edge", "firefox"], &beats);
        assert!(!got.is_empty());
        assert!(got.iter().all(|(_, a)| matches!(
            a,
            Action::Warn { browser: "firefox", .. } | Action::SoftClose { browser: "firefox" } | Action::ForceClose { browser: "firefox" }
        )));
    }

    #[test]
    fn closing_it_yourself_inside_the_warning_ends_it() {
        let mut t = Tracker::default();
        run(&mut t, 0, 5_000, &["firefox"], &no_beats);
        assert!(run(&mut t, 6_000, 20_000, &[], &no_beats).is_empty());
    }

    #[test]
    fn a_beat_arriving_inside_the_warning_saves_it() {
        // This is also how a just-launched browser with Web Guard survives.
        let mut t = Tracker::default();
        run(&mut t, 0, 4_000, &["chrome"], &no_beats);
        let beats = |_: &str| Some(5_000);
        // Said once, on the tick the beat arrives (logged as lockdown-cleared).
        assert_eq!(run(&mut t, 5_000, 30_000, &["chrome"], &beats), vec![(5_000, Action::Cleared { browser: "chrome" })]);
    }

    #[test]
    fn a_warning_that_ends_without_cover_is_not_called_cleared() {
        // Closed by hand: no Cleared.
        let mut t = Tracker::default();
        run(&mut t, 0, 5_000, &["firefox"], &no_beats);
        assert!(run(&mut t, 6_000, 20_000, &[], &no_beats).is_empty());
        // Gone offline mid-warning: the rule stops applying, but it isn't covered.
        let mut t = Tracker::default();
        let beats = |_: &str| Some(0);
        let got = run_plain(&mut t, 1_000, 62_000, true, true, &beats);
        assert_eq!(got, vec![(60_000, Action::Warn { browser: "chrome", lost_web_guard: true })]);
        assert!(run_plain(&mut t, 63_000, 80_000, false, true, &beats).is_empty());
        // Not warned at all, then covered: nothing either.
        let mut t = Tracker::default();
        run(&mut t, 0, 2_000, &[], &no_beats);
        run(&mut t, 3_000, 4_000, &["chrome"], &no_beats);
        assert!(run(&mut t, 5_000, 10_000, &["chrome"], &|_: &str| Some(5_000)).is_empty());
    }

    #[test]
    fn a_browser_that_exits_after_the_soft_close_is_reported_as_exited_not_forced() {
        let mut t = Tracker::default();
        let got = run(&mut t, 0, 10_000, &["firefox"], &no_beats);
        assert_eq!(got.last(), Some(&(10_000, Action::SoftClose { browser: "firefox" })));
        let got = run(&mut t, 11_000, 15_000, &[], &no_beats);
        assert_eq!(got, vec![(11_000, Action::Exited { browser: "firefox" })]);
        // One that doesn't exit is forced, with no Exited.
        let mut t = Tracker::default();
        let got = run(&mut t, 0, 13_000, &["firefox"], &no_beats);
        assert!(got.contains(&(12_000, Action::ForceClose { browser: "firefox" })));
        assert!(!got.iter().any(|(_, a)| matches!(a, Action::Exited { .. })));
    }

    #[test]
    fn a_relaunch_is_closed_in_about_5_s_with_no_new_warning() {
        let mut t = Tracker::default();
        run(&mut t, 0, 12_000, &["firefox"], &no_beats);
        run(&mut t, 13_000, 20_000, &[], &no_beats);
        let got = run(&mut t, 21_000, 30_000, &["firefox"], &no_beats);
        assert_eq!(got[0], (24_000, Action::SoftClose { browser: "firefox" }));
        assert_eq!(got[1], (26_000, Action::ForceClose { browser: "firefox" }));
        assert!(got.iter().all(|(_, a)| !matches!(a, Action::Warn { .. })));
        // 26 - 21: gone about 5 s after it came back.
    }

    #[test]
    fn it_keeps_being_closed_for_the_whole_session() {
        let mut t = Tracker::default();
        run(&mut t, 0, 12_000, &["firefox"], &no_beats);
        for start in [20_000u64, 40_000, 60_000] {
            run(&mut t, start - 1_000, start - 1_000, &[], &no_beats);
            let got = run(&mut t, start, start + 6_000, &["firefox"], &no_beats);
            assert!(got.iter().any(|(_, a)| matches!(a, Action::ForceClose { .. })), "{}", start);
        }
    }

    #[test]
    fn a_relaunch_with_web_guard_working_now_is_allowed() {
        let mut t = Tracker::default();
        run(&mut t, 0, 12_000, &["chrome"], &no_beats);
        run(&mut t, 13_000, 20_000, &[], &no_beats);
        let beats = |_: &str| Some(22_000);
        let got = run(&mut t, 21_000, 40_000, &["chrome"], &beats);
        assert!(got.iter().all(|(_, a)| !matches!(a, Action::ForceClose { .. })));
    }

    #[test]
    fn a_warning_that_ran_out_while_asleep_starts_again() {
        let mut t = Tracker::default();
        run(&mut t, 0, 5_000, &["firefox"], &no_beats);
        // Slept an hour: nothing closes straight away.
        let got = run(&mut t, 3_600_000, 3_609_000, &["firefox"], &no_beats);
        assert!(got.is_empty());
        let got = run(&mut t, 3_610_000, 3_610_000, &["firefox"], &no_beats);
        assert_eq!(got[0].1, Action::SoftClose { browser: "firefox" });
    }

    /// A session that blocks sites, without lockdown.
    fn run_plain(
        tracker: &mut Tracker,
        from: u64,
        to: u64,
        online: bool,
        blocks_sites: bool,
        beats: &dyn Fn(&str) -> Option<u64>,
    ) -> Vec<(u64, Action)> {
        let mut out = Vec::new();
        let mut now = from;
        while now <= to {
            let t = Tick {
                now,
                lockdown: false,
                blocks_sites,
                online,
                running: &["chrome"],
                last_beat: beats,
                held: &|_| false,
                fresh_ms: 60_000,
            };
            for a in tracker.tick(&t) {
                out.push((now, a));
            }
            now += 1_000;
        }
        out
    }

    #[test]
    fn without_lockdown_a_browser_that_never_beat_is_left_alone() {
        let mut t = Tracker::default();
        assert!(run_plain(&mut t, 0, 200_000, true, true, &no_beats).is_empty());
    }

    #[test]
    fn disabling_web_guard_mid_session_warns_then_closes_until_the_session_ends() {
        let mut t = Tracker::default();
        let beats = |_: &str| Some(0);
        let got = run_plain(&mut t, 1_000, 72_000, true, true, &beats);
        assert_eq!(
            got,
            vec![
                (60_000, Action::Warn { browser: "chrome", lost_web_guard: true }),
                (70_000, Action::SoftClose { browser: "chrome" }),
                (72_000, Action::ForceClose { browser: "chrome" }),
            ]
        );
        // Comes back with Web Guard beating again: still closed, straight away.
        let beating_again = |_: &str| Some(90_000);
        let mut t2 = run_plain(&mut t, 90_000, 92_000, true, true, &beating_again);
        assert_eq!(t2.remove(0), (90_000, Action::SoftClose { browser: "chrome" }));
    }

    #[test]
    fn mid_session_rule_needs_online_and_a_session_that_blocks_sites() {
        let beats = |_: &str| Some(0);
        let mut offline = Tracker::default();
        assert!(run_plain(&mut offline, 1_000, 200_000, false, true, &beats).is_empty());
        let mut apps_only = Tracker::default();
        assert!(run_plain(&mut apps_only, 1_000, 200_000, true, false, &beats).is_empty());
    }

    #[test]
    fn waking_up_isnt_mistaken_for_web_guard_going_quiet() {
        let mut t = Tracker::default();
        let beats = |_: &str| Some(0);
        run_plain(&mut t, 1_000, 5_000, true, true, &beats);
        // Slept an hour, and it beats within the minute after waking.
        assert!(run_plain(&mut t, 3_600_000, 3_630_000, true, true, &beats).is_empty());
        let beating = |_: &str| Some(3_631_000);
        assert!(run_plain(&mut t, 3_631_000, 3_690_000, true, true, &beating).is_empty());
    }

    #[test]
    fn a_browser_just_opened_gets_time_to_beat_before_any_warning() {
        let mut t = Tracker::default();
        run(&mut t, 0, 2_000, &[], &no_beats);
        let beats = |_: &str| Some(5_000);
        // Opened at 3 s, beats at 5 s: never warned.
        run(&mut t, 3_000, 4_000, &["chrome"], &no_beats);
        assert!(run(&mut t, 5_000, 30_000, &["chrome"], &beats).is_empty());
        // Opened with nothing behind it: warned after the grace.
        let mut t = Tracker::default();
        run(&mut t, 0, 2_000, &[], &no_beats);
        let got = run(&mut t, 3_000, 9_000, &["firefox"], &no_beats);
        assert_eq!(got, vec![(8_000, Action::Warn { browser: "firefox", lost_web_guard: false })]);
    }

    #[test]
    fn web_guard_disabled_mid_session_is_closed_within_about_47_s_with_the_real_window() {
        // Last beat at 0, then Web Guard is turned off. FRESH_MS (35 s) to go
        // stale, the 10 s warning, then 2 s to force.
        let mut t = Tracker::default();
        let mut got = Vec::new();
        let mut now = 1_000;
        while now <= 70_000 {
            let tick = Tick {
                now,
                lockdown: false,
                blocks_sites: true,
                online: true,
                running: &["chrome"],
                last_beat: &|_| Some(0),
                held: &|_| false,
                fresh_ms: crate::heartbeat::FRESH_MS,
            };
            got.extend(t.tick(&tick).into_iter().map(|a| (now, a)));
            now += 1_000;
        }
        assert_eq!(crate::heartbeat::FRESH_MS, 35_000);
        // (It never really exits here, so it keeps being closed after that.)
        assert_eq!(got[..3].to_vec(), vec![
            (35_000, Action::Warn { browser: "chrome", lost_web_guard: true }),
            (45_000, Action::SoftClose { browser: "chrome" }),
            (47_000, Action::ForceClose { browser: "chrome" }),
        ]);
    }

    #[test]
    fn a_held_browser_isnt_warned_until_the_hold_ends() {
        let mut t = Tracker::default();
        let mut got = Vec::new();
        for now in (0..=20_000u64).step_by(1_000) {
            let tick = Tick {
                now,
                lockdown: true,
                blocks_sites: true,
                online: true,
                running: &["edge"],
                last_beat: &no_beats,
                held: &|_| now < 4_000,
                fresh_ms: 60_000,
            };
            got.extend(t.tick(&tick).into_iter().map(|a| (now, a)));
        }
        // Running all along, so warned as soon as the hold ends; closed 10 s on.
        assert_eq!(got[0], (4_000, Action::Warn { browser: "edge", lost_web_guard: false }));
        assert_eq!(got[1], (14_000, Action::SoftClose { browser: "edge" }));
    }

    #[test]
    fn a_hold_never_ends_a_warning_that_has_started() {
        let mut t = Tracker::default();
        let mut got = Vec::new();
        for now in (0..=12_000u64).step_by(1_000) {
            let tick = Tick {
                now,
                lockdown: true,
                blocks_sites: true,
                online: true,
                running: &["edge"],
                last_beat: &no_beats,
                held: &|_| now >= 2_000,
                fresh_ms: 60_000,
            };
            got.extend(t.tick(&tick).into_iter().map(|a| (now, a)));
        }
        assert_eq!(got[0], (0, Action::Warn { browser: "edge", lost_web_guard: false }));
        assert!(got.contains(&(10_000, Action::SoftClose { browser: "edge" })));
    }

    #[test]
    fn a_new_session_starts_clean() {
        let mut t = Tracker::default();
        run(&mut t, 0, 12_000, &["firefox"], &no_beats);
        t.reset();
        let got = run(&mut t, 20_000, 20_000, &["firefox"], &no_beats);
        assert_eq!(got, vec![(20_000, Action::Warn { browser: "firefox", lost_web_guard: false })]);
    }
}
