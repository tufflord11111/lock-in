/**
 * A friend's node that the rules refuse until they add you back, and cancel
 * when they remove you (The Pack). Pure: the subscription is passed in, so it
 * is tested without Firebase (listenAgain.test.ts).
 *
 * Their accept happens in nodes only they can read, so it can't be listened to.
 * What tells us is their request back (useFriends.addBack): `again()` takes the
 * node up at once. The phone app and 1.3.x don't send one, so a refused node
 * is also asked for every WAITING_MS while the window is on screen.
 */
export const WAITING_MS = 2_000;

export type Subscribe = (onNode: (value: unknown) => void, onRefused: () => void) => () => void;

export interface Listening {
  /** They may have added you back: ask now. Nothing while the node is already being listened to. */
  again: () => void;
  stop: () => void;
}

export function listenAgain(
  subscribe: Subscribe,
  onNode: (value: unknown) => void,
  onRefused: () => void,
  hidden: () => boolean = () => false
): Listening {
  let off = () => {};
  let timer: ReturnType<typeof setTimeout> | undefined;
  const start = () => {
    timer = undefined;
    off = subscribe(onNode, () => {
      onRefused();
      wait();
    });
  };
  const wait = () => {
    timer = setTimeout(() => (hidden() ? wait() : start()), WAITING_MS);
  };
  start();
  return {
    again: () => {
      if (timer === undefined) return;
      clearTimeout(timer);
      start();
    },
    stop: () => {
      clearTimeout(timer);
      timer = undefined;
      off();
    },
  };
}
