import buildInfo from "virtual:build-info";
import { LocalLibrary } from "../lib/local/library";
import type { MediaPlayer } from "../lib/player/mediaPlayer";
import { Store } from "../lib/store";
import { RoomSession } from "../lib/sync/room";
import type { DeviceAuth } from "../lib/syncplay/yarmiplay";
import { BrowserDeviceKeys } from "../lib/yarmiplay/deviceKeys";
import { sources } from "./media";
import { changeSettings, onSettingsChanged, settings } from "./settings";

/** The app's one of everything: settings, this device's files, the player and the room. */

export { changeSettings, settings } from "./settings";
onSettingsChanged((next) => session.value?.updateSettings(next));

export const library = new LocalLibrary();
void library.restore();

/** This browser's device keys, named as Settings > Syncing says at the time they're used. */
const keys = new BrowserDeviceKeys("");
const deviceAuth: DeviceAuth = {
  get deviceName() {
    return settings.value.deviceName;
  },
  publicKey: (id) => keys.publicKey(id),
  sign: (id, message) => keys.sign(id, message),
};

/** The room session, made once the player exists (it needs the player's canvases). */
export const session = new Store<RoomSession | null>(null);
export const player = new Store<MediaPlayer | null>(null);

// A first visit has nothing new to tell (WhatsNew.kt's onLaunch): it only remembers this version, without a card.
// After [session], which a settings change reaches.
if (!settings.value.lastSeenVersion) changeSettings((s) => ({ ...s, lastSeenVersion: buildInfo.version }));

export function attachPlayer(p: MediaPlayer) {
  player.set(p);
  session.set(new RoomSession(p, library, settings.value, deviceAuth, buildInfo.version, (s) => settings.set(s), () => sources.value));
}

/** Where the app is: the hash route. */
export const route = new Store(location.hash || "#/");
addEventListener("hashchange", () => route.set(location.hash || "#/"));

export function go(to: string) {
  if (location.hash !== to) location.hash = to;
  else route.set(to);
}

export const version = buildInfo.version;

// For the end-to-end tests and for looking into a room from the browser's console.
(globalThis as unknown as { ytv: unknown }).ytv = { settings, session, player, library };
