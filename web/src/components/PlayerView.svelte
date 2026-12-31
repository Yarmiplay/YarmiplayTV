<script lang="ts">
  import { onMount } from "svelte";
  import { attachPlayer, changeSettings, go, session as sessionStore, settings } from "../app/context";
  import type { AssOverride } from "../lib/data/settings";
  import { FileSource, HttpSource, type ByteSource } from "../lib/player/bytes";
  import { MediaPlayer, type PlayerState } from "../lib/player/mediaPlayer";
  import { approach, barsFromFrequency, idle, showSpectrum } from "../lib/player/spectrum";
  import { SeekFrames } from "../lib/player/seekFrames";
  import { dropSeek, jpegUrl, seekOffer, sheetUrl, sidecarLanguage, trickplayTile } from "../lib/media/seekThumbs";
  import type { FeedMessage, PlaylistStatus } from "../lib/sync/room";
  import { followsOperators, type RoomState } from "../lib/syncplay/client";
  import * as ManagedRooms from "../lib/syncplay/managedRooms";
  import { chapterBoundaries, chapterTitleAt } from "../lib/player/chapterMarks";
  import { formatTime } from "../lib/syncplay/models";
  import { anilist, mal, skip } from "../app/watching";
  import { isQuestion, noticeShowMillis, type MalNotice } from "../lib/mal/service";
  import { saveSeekPosition } from "../lib/data/seekPositions";
  import type { SkipSegment } from "../lib/skip/segment";
  import type { IconName } from "../lib/ui/icons";
  import * as FileNames from "../lib/media/fileNames";
  import { shownTitle } from "../lib/media";
  import { roomStatusKey, roomStatusStep } from "../lib/player/roomStatus";
  import ChatPanel from "./ChatPanel.svelte";
  import Icon from "./Icon.svelte";
  import MalPanel from "./MalPanel.svelte";
  import AniListPanel from "./AniListPanel.svelte";
  import PeoplePanel from "./PeoplePanel.svelte";
  import PlaylistPanel from "./PlaylistPanel.svelte";
  import SubtitleSearchPanel from "./SubtitleSearchPanel.svelte";

  /** The player screen (MobilePlayer.kt for the web): always mounted, shown when [visible]. */
  let { visible }: { visible: boolean } = $props();

  let stage: HTMLDivElement;
  let videoCanvas: HTMLCanvasElement;
  let vizCanvas = $state<HTMLCanvasElement | undefined>();
  let vizLevels = idle(0);
  let subtitleCanvas: HTMLCanvasElement;
  let pictureSubtitleCanvas: HTMLCanvasElement;
  let chatInput: HTMLInputElement | undefined = $state();
  let player = $state<MediaPlayer | null>(null);
  let s = $state<PlayerState | null>(null);
  let room = $state<RoomState | null>(null);
  let status = $state<PlaylistStatus>({ kind: "idle" });
  let toast = $state<FeedMessage | null>(null);
  let panel = $state<"playlist" | "room" | "chat" | "audio" | "subtitles" | "mal" | null>(null);
  let skipPrompt = $state<{ segment: SkipSegment; label: string } | null>(null);
  let segments = $state<SkipSegment[]>([]);
  let malNotice = $state<MalNotice | null>(null);
  let malTimer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => skip.prompt.subscribe((p) => (skipPrompt = p)));
  $effect(() => skip.segments.subscribe((s) => (segments = s)));
  let trackerTab = $state<"mal" | "anilist">(anilist.signedIn && !mal.signedIn ? "anilist" : "mal");
  $effect(() =>
    mal.notice.subscribe((n) => {
      malNotice = n;
      clearTimeout(malTimer);
      if (n) malTimer = setTimeout(() => (malNotice = null), noticeShowMillis(n));
    }),
  );
  $effect(() =>
    anilist.notice.subscribe((n) => {
      if (!n) return;
      malNotice = n;
      clearTimeout(malTimer);
      malTimer = setTimeout(() => (malNotice = null), noticeShowMillis(n));
    }),
  );
  let controlsShown = $state(true);
  let hover = $state<{ x: number; time: number } | null>(null);
  let dragging = $state<number | null>(null);
  let seekNote = $state<string | null>(null);
  let preview: HTMLCanvasElement | undefined = $state();
  let previewShown = $state(false);
  let seekFrames: Promise<SeekFrames | null> | null = null;
  let seekFramesFor: unknown = null;
  let subtitleFile: HTMLInputElement | undefined = $state();
  let searchingOnlineSubs = $state(false);
  const sheets = new Map<string, Promise<Blob | null>>();

  function cachedBlob(url: string): Promise<Blob | null> {
    let pending = sheets.get(url);
    if (!pending) {
      pending = fetch(url).then((r) => (r.ok ? r.blob() : null)).catch(() => null);
      sheets.set(url, pending);
    }
    return pending;
  }

  async function pickedSubtitle(event: Event) {
    const input = event.currentTarget as HTMLInputElement;
    const file = input.files?.[0];
    input.value = "";
    if (!file) return;
    await player?.addExternalSubtitle(file.name, await file.text(), sidecarLanguage(file.name), true);
  }
  let hideTimer: ReturnType<typeof setTimeout> | undefined;
  let toastTimer: ReturnType<typeof setTimeout> | undefined;
  let noteTimer: ReturnType<typeof setTimeout> | undefined;

  const session = $derived($sessionStore);
  const inRoom = $derived(room?.status === "CONNECTED");
  const readyCount = $derived(room?.users.filter((u) => u.isReady).length ?? 0);
  const roomCue = $derived(room ? roomStatusKey(room.status, room.room, room.users.length, readyCount) : null);
  let roomSeen: string | null = null;
  let roomUntil = 0;
  let roomStatusShown = $state(false);
  let roomStatusTimer: ReturnType<typeof setTimeout> | undefined;
  $effect(() => {
    const enabled = $settings.playback.showRoomStatus;
    const key = roomCue;
    if (!enabled || key === null) {
      roomStatusShown = false;
      return () => clearTimeout(roomStatusTimer);
    }
    const now = Date.now();
    const step = roomStatusStep(roomSeen, key, now, roomUntil);
    roomSeen = step.seen;
    roomUntil = step.until;
    roomStatusShown = step.show;
    if (step.show) {
      roomStatusTimer = setTimeout(() => {
        roomStatusShown = Date.now() < roomUntil;
      }, Math.max(1, step.until - now));
    }
    return () => clearTimeout(roomStatusTimer);
  });
  const seekStep = $derived($settings.playback.seekStepSeconds);
  let voiceMicLive = $state(false);
  let voiceAvailable = $state(false);
  let voiceMembershipIsLeave = $state(false);
  let voiceShowMic = $state(false);
  let voiceSelfMuted = $state(false);
  let voiceMicLevel = $state(0);
  let speakingNames = $state<string[]>([]);
  $effect(() => {
    const v = session?.voice;
    if (!v) {
      voiceMicLive = false;
      voiceAvailable = false;
      voiceMembershipIsLeave = false;
      voiceShowMic = false;
      voiceSelfMuted = false;
      voiceMicLevel = 0;
      speakingNames = [];
      return;
    }
    const stopUi = v.ui.subscribe((ui) => {
      voiceMicLive = !!ui.showMic && ui.connected && !ui.selfMuted && ui.transmitting;
      voiceAvailable = !!ui.available;
      voiceMembershipIsLeave = !!ui.membershipIsLeave;
      voiceShowMic = !!ui.showMic;
      voiceSelfMuted = !!ui.selfMuted;
      const self = ui.participantId;
      speakingNames = ui.peers
        .filter((p) => p.participantId !== self && ui.speakingIds.has(p.participantId))
        .map((p) => p.username)
        .filter((n, i, a) => a.indexOf(n) === i);
    });
    const levelPoll = setInterval(() => {
      voiceMicLevel = voiceMicLive ? v.captureLevel() : 0;
    }, 33);
    return () => {
      stopUi();
      clearInterval(levelPoll);
    };
  });

  // The visualiser reads only what it needs from the player's state, which is replaced five times a second: read
  // whole, it put the bars back to their resting shape and restarted the animation at every update, so they snapped.
  const vizFile = $derived(s?.loaded && !s.video ? s.name : "");
  const vizAudioOnly = $derived(showSpectrum(!!s?.loaded, !!s?.video, s?.audioTrack != null));
  const vizHold = $derived(!s || s.paused || s.buffering);

  $effect(() => {
    void vizFile;
    vizLevels = idle(0);
  });

  $effect(() => {
    const canvas = vizCanvas;
    const audioOnly = vizAudioOnly;
    const hold = vizHold;
    if (!canvas || !audioOnly) return;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    let last = 0;
    let raf = 0;
    // The theme's colour, read again at most once a second rather than at every frame.
    let accent = "";
    let accentAt = -Infinity;
    const paint = (now: number) => {
      const dt = last ? Math.min(0.05, (now - last) / 1000) : 0;
      last = now;
      if (!hold) {
        const freq = player?.spectrum();
        const target = freq ? barsFromFrequency(freq) : idle(now / 1000);
        vizLevels = approach(vizLevels, target, dt);
      }
      const dpr = window.devicePixelRatio || 1;
      const width = canvas.clientWidth;
      const height = canvas.clientHeight;
      if (width > 0 && height > 0 && (canvas.width !== Math.floor(width * dpr) || canvas.height !== Math.floor(height * dpr))) {
        canvas.width = Math.floor(width * dpr);
        canvas.height = Math.floor(height * dpr);
      }
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, width, height);
      if (now - accentAt > 1000) {
        accent = getComputedStyle(document.documentElement).getPropertyValue("--accent").trim() || "#b98be6";
        accentAt = now;
      }
      const n = vizLevels.length;
      const gap = width * 0.008;
      const barW = (width - gap * (n + 1)) / n;
      const base = height * 0.9;
      const maxH = height * 0.34;
      for (let i = 0; i < n; i++) {
        const h = Math.max(4, maxH * vizLevels[i]);
        const x = gap + i * (barW + gap);
        const gradient = ctx.createLinearGradient(0, base - h, 0, base);
        gradient.addColorStop(0, accent);
        gradient.addColorStop(1, "transparent");
        ctx.fillStyle = gradient;
        ctx.beginPath();
        ctx.roundRect(x, base - h, barW, h, barW / 2);
        ctx.fill();
      }
      if (!hold) raf = requestAnimationFrame(paint);
    };
    raf = requestAnimationFrame(paint);
    return () => cancelAnimationFrame(raf);
  });

  onMount(() => {
    const p = new MediaPlayer(videoCanvas, subtitleCanvas, pictureSubtitleCanvas);
    player = p;
    attachPlayer(p);
    const stops = [p.subscribe((state) => (s = state))];
    (window as unknown as { playerLab: unknown }).playerLab = { player: p };
    return () => {
      stops.forEach((stop) => stop());
      void p.close();
    };
  });

  $effect(() => {
    if (!session) return;
    const stops = [
      session.room.subscribe((r) => (room = r)),
      session.status.subscribe((st) => (status = st)),
      session.toasts.subscribe((t) => {
        // Chat pops up over the video only when Settings asks for it, and not while the chat panel shows it.
        if (!t || (t.from && (panel === "chat" || !$settings.chatOnVideo))) return;
        toast = t;
        clearTimeout(toastTimer);
        const duration = t.isError ? 6000 : t.text.includes("jumped") ? 2000 : 3500;
        toastTimer = setTimeout(() => (toast = null), duration);
      }),
    ];
    return () => stops.forEach((stop) => stop());
  });

  // The system's media controls (keyboard media keys, lock screen, the taskbar's controls): Media Session.
  // Only what they show is read here, not the player's state, which changes five times a second while playing.
  const sessionLoaded = $derived(!!s?.loaded);
  const sessionTitle = $derived(s ? shownTitle(s.mediaTitle || s.name) : "");
  const sessionArtist = $derived(s?.mediaArtist || (room && inRoom ? `Comfyplay · ${ManagedRooms.display(room.room)}` : "Comfyplay"));
  const sessionCover = $derived(s?.coverUrl ?? null);
  $effect(() => {
    if (!("mediaSession" in navigator) || !sessionLoaded) return;
    navigator.mediaSession.metadata = new MediaMetadata({
      title: sessionTitle,
      artist: sessionArtist,
      artwork: sessionCover
        ? [{ src: sessionCover }]
        : [{ src: "./favicon.svg", sizes: "any", type: "image/svg+xml" }],
    });
    const handlers: [MediaSessionAction, MediaSessionActionHandler][] = [
      ["play", () => player?.setPaused(false)],
      ["pause", () => player?.setPaused(true)],
      ["seekbackward", () => seekBy(-seekStep)],
      ["seekforward", () => seekBy(seekStep)],
      [
        "seekto",
        (d) => {
          if (d.seekTime !== undefined) {
            player?.seek(d.seekTime);
            const fileName = session?.nowPlaying.value?.fileName ?? s?.name;
            if (fileName && d.seekTime > 0) saveSeekPosition(fileName, d.seekTime);
          }
        },
      ],
      ["previoustrack", () => session?.skip(false)],
      ["nexttrack", () => session?.skip(true)],
    ];
    for (const [action, handler] of handlers) {
      try {
        navigator.mediaSession.setActionHandler(action, handler);
      } catch {
        // Not every browser has every action.
      }
    }
  });
  $effect(() => {
    if (!("mediaSession" in navigator) || !s?.loaded) return;
    navigator.mediaSession.playbackState = s.paused ? "paused" : "playing";
    try {
      navigator.mediaSession.setPositionState({ duration: s.duration, position: Math.min(s.position, s.duration), playbackRate: s.speed });
    } catch {
      // A duration of 0 (still opening) is refused.
    }
  });

  function poke() {
    controlsShown = true;
    clearTimeout(hideTimer);
    hideTimer = setTimeout(() => {
      if (!s?.paused && !panel && dragging === null) controlsShown = false;
    }, 3000);
  }

  function togglePlay() {
    if (!player || !s?.loaded) return;
    player.setPaused(!player.isPaused);
    poke();
  }

  /** The chapter that has started by [time], when this file has one. */
  function chapterName(time: number): string | null {
    if (!s || !(s.duration > 0)) return null;
    return chapterTitleAt(chapterBoundaries(s.chapters, s.duration), time);
  }

  /** A quick seek, and a short note of where it landed (1.8.9). */
  function seekBy(delta: number) {
    if (!player || !s?.loaded) return;
    const to = Math.max(0, Math.min(player.position + delta, s.duration));
    player.seek(to);
    const fileName = session?.nowPlaying.value?.fileName ?? s?.name;
    if (fileName && to > 0) saveSeekPosition(fileName, to);
    const chapter = chapterName(to);
    seekNote = `${delta > 0 ? "+" : "−"}${Math.abs(delta)} s · ${formatTime(to)}${chapter ? ` · ${chapter}` : ""}`;
    clearTimeout(noteTimer);
    noteTimer = setTimeout(() => (seekNote = null), 1200);
    poke();
  }

  // Where to resume: written every few seconds while playing (not at each of the player's five updates a second),
  // when paused, and when the page is hidden or closed.
  const RESUME_SAVE_MS = 5000;
  let resumeSavedAt = 0;
  let resumeSaved = -1;
  /** The last position seen and its file, kept so it's written when the file changes or the page goes. */
  let resumeLatest: { fileName: string; position: number } | null = null;
  function rememberPosition(fileName: string, position: number) {
    if (position <= 0) return;
    saveSeekPosition(fileName, position);
    resumeSavedAt = performance.now();
    resumeSaved = position;
  }
  $effect(() => {
    if (!s?.loaded || s.position <= 0) return;
    const fileName = session?.nowPlaying.value?.fileName ?? s.name;
    if (!fileName) return;
    const before = resumeLatest;
    resumeLatest = { fileName, position: s.position };
    if (before && before.fileName !== fileName) {
      rememberPosition(before.fileName, before.position);
      resumeSaved = -1;
      resumeSavedAt = 0;
    }
    const due = s.paused ? Math.abs(s.position - resumeSaved) > 0.01 : performance.now() - resumeSavedAt >= RESUME_SAVE_MS;
    if (due) rememberPosition(fileName, s.position);
  });
  $effect(() => {
    const flush = () => {
      if (resumeLatest) rememberPosition(resumeLatest.fileName, resumeLatest.position);
    };
    const hidden = () => document.visibilityState === "hidden" && flush();
    addEventListener("pagehide", flush);
    document.addEventListener("visibilitychange", hidden);
    return () => {
      flush();
      removeEventListener("pagehide", flush);
      document.removeEventListener("visibilitychange", hidden);
    };
  });

  /** The newest time a picture was asked for while one was being made; only that one is made next. */
  let previewWanted: number | null = null;
  let previewBusy = false;
  /** Bumped when the pictures are hidden, so one still being made isn't shown after. */
  let previewGeneration = 0;
  /** The last Jellyfin trickplay sheet, decoded once for all its tiles. */
  let sheet: { url: string; bitmap: Promise<ImageBitmap | null> } | null = null;

  /** Asks for the picture at [time]. The pointer moves faster than pictures are made: one at a time, the newest. */
  function requestPreview(time: number) {
    previewWanted = time;
    if (previewBusy) return;
    previewBusy = true;
    void (async () => {
      try {
        while (previewWanted !== null) {
          const next = previewWanted;
          previewWanted = null;
          await showPreview(next).catch(() => {});
        }
      } finally {
        previewBusy = false;
      }
    })();
  }

  function decodedSheet(url: string): Promise<ImageBitmap | null> {
    if (sheet?.url !== url) {
      dropSheet();
      sheet = { url, bitmap: cachedBlob(url).then((blob) => (blob ? createImageBitmap(blob) : null)).catch(() => null) };
    }
    return sheet.bitmap;
  }

  function dropSheet() {
    void sheet?.bitmap.then((b) => b?.close());
    sheet = null;
  }

  /** The picture at [time] under the seek bar: a server's stored frame, or the keyframe read from the file. */
  async function showPreview(time: number) {
    const generation = previewGeneration;
    const key = session?.nowPlaying.value?.key ?? null;
    const offer = key ? seekOffer(key) : null;
    if (offer?.kind === "jellyfin") {
      const tile = trickplayTile(offer.set, time);
      if (tile) {
        const full = await decodedSheet(sheetUrl(offer, tile.sheet));
        if (full) {
          const w = Math.min(tile.width, full.width - tile.x);
          const h = Math.min(tile.height, full.height - tile.y);
          if (w > 0 && h > 0) {
            drawPreview(await createImageBitmap(full, tile.x, tile.y, w, h), generation);
            return;
          }
        }
      }
    } else if (offer?.kind === "plex" && key) {
      const blob = await fetch(jpegUrl(offer, time)).then((r) => (r.ok ? r.blob() : null)).catch(() => null);
      if (!blob) dropSeek(key);
      else {
        drawPreview(await createImageBitmap(blob), generation);
        return;
      }
    }
    const byteSource = await previewSource(key, player?.source ?? null);
    if (!byteSource) {
      if (generation === previewGeneration) previewShown = false;
      return;
    }
    if (seekFramesFor !== byteSource) {
      void seekFrames?.then((f) => f?.close());
      seekFramesFor = byteSource;
      seekFrames = SeekFrames.open(byteSource);
    }
    const frames = await seekFrames;
    const bitmap = await frames?.frame(time, 160);
    if (!bitmap || !preview) return;
    drawPreview(bitmap, generation);
  }

  function drawPreview(bitmap: ImageBitmap, generation: number) {
    if (!preview || generation !== previewGeneration) {
      bitmap.close();
      return;
    }
    preview.width = bitmap.width;
    preview.height = bitmap.height;
    preview.getContext("2d")?.drawImage(bitmap, 0, 0);
    bitmap.close();
    previewShown = true;
  }

  let remotePreview: Promise<ByteSource | null> | null = null;
  let remotePreviewKey: string | null = null;

  /** A file on this device, or a second range reader for a stream so playback is left alone. */
  async function previewSource(key: string | null, playing: ByteSource | null): Promise<ByteSource | null> {
    if (playing instanceof FileSource) return playing;
    if (key && (key.startsWith("http://") || key.startsWith("https://"))) {
      if (remotePreviewKey !== key) {
        remotePreviewKey = key;
        remotePreview = HttpSource.open(key, { name: "preview" }).catch(() => null);
      }
      return remotePreview;
    }
    return null;
  }

  /** Done with pictures for now: the second FFmpeg lets go of the file. */
  function hidePreview() {
    previewGeneration++;
    previewWanted = null;
    previewShown = false;
    dropSheet();
    void seekFrames?.then((f) => f?.close());
    seekFrames = null;
    seekFramesFor = null;
    void remotePreview?.then((source) => source?.close());
    remotePreview = null;
    remotePreviewKey = null;
  }

  function trackTime(event: PointerEvent, track: HTMLElement): number {
    const box = track.getBoundingClientRect();
    const fraction = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
    return fraction * (s?.duration ?? 0);
  }

  async function screenshot(withSubtitles: boolean) {
    const blob = await player?.screenshot(withSubtitles);
    if (!blob) return;
    const a = document.createElement("a");
    a.href = URL.createObjectURL(blob);
    a.download = `${(s?.name ?? "frame").replace(/\.[^.]+$/, "")} ${formatTime(player!.position).replace(/:/g, "-")}.png`;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 5000);
    session?.postLocal(withSubtitles ? "Saved a screenshot" : "Saved a screenshot without the subtitles");
  }

  let fullscreen = $state(false);
  $effect(() => {
    const changed = () => (fullscreen = document.fullscreenElement !== null);
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  });
  /** Material's replay and forward icons carry their seconds; other steps get the plain arrows. */
  const stepIcons = $derived<[IconName, IconName]>(
    seekStep === 5 ? ["replay_5", "forward_5"] : seekStep === 10 ? ["replay_10", "forward_10"] : seekStep === 30 ? ["replay_30", "forward_30"] : ["fast_rewind", "fast_forward"],
  );
  const PANELS: { key: "playlist" | "room" | "chat" | "audio" | "subtitles" | "mal"; label: string; icon: IconName }[] = [
    { key: "playlist", label: "Playlist", icon: "queue_music" },
    { key: "room", label: "Room", icon: "groups" },
    { key: "chat", label: "Chat", icon: "forum" },
    { key: "audio", label: "Audio", icon: "graphic_eq" },
    { key: "subtitles", label: "Subtitles", icon: "subtitles" },
    { key: "mal", label: "MyAnimeList", icon: "fact_check" },
  ];

  async function toggleFullscreen() {
    if (document.fullscreenElement) await document.exitFullscreen();
    else await stage.requestFullscreen().catch(() => {});
  }

  function volume(delta: number) {
    if (!player || !s) return;
    player.setVolume(Math.min(1, Math.max(0, s.volume + delta)), false);
  }

  function pickFile(event: Event, manual: boolean) {
    const file = (event.target as HTMLInputElement).files?.[0];
    (event.target as HTMLInputElement).value = "";
    if (!file || !session) return;
    if (manual) void session.resolveManually(file);
    else void session.playLocal(file, inRoom);
  }

  /** The desktop app's keys (Shortcuts.kt). */
  function onKey(event: KeyboardEvent) {
    if (!visible || !player) return;
    const target = event.target as HTMLElement;
    // Typing goes to text fields; a file picker or a checkbox that keeps the focus mustn't swallow the keys.
    const typing = target.closest('input:not([type="file"]):not([type="checkbox"]):not([type="radio"]), textarea, select');
    if (typing && event.key !== "Escape") return;
    const key = event.key.length === 1 ? event.key.toLowerCase() : event.key;
    // Ctrl+M = room mic (same as Room tab). Meta+M left alone (macOS minimize). Plain M = video mute.
    if (event.ctrlKey && !event.altKey && !event.metaKey && key === "m") {
      const ui = session?.voice.ui.value;
      if (ui?.showMic) {
        session!.voice.setSelfMuted(!ui.selfMuted);
        event.preventDefault();
      }
      return;
    }
    if (event.ctrlKey || event.altKey || event.metaKey) return;
    switch (key) {
      case " ":
      case "k":
        togglePlay();
        break;
      case "ArrowLeft":
      case "j":
        seekBy(-seekStep);
        break;
      case "ArrowRight":
      case "l":
        seekBy(seekStep);
        break;
      case "ArrowUp":
        volume(0.05);
        break;
      case "ArrowDown":
        volume(-0.05);
        break;
      case "m":
        player.setVolume(s?.volume ?? 1, !s?.muted);
        break;
      case "f":
        void toggleFullscreen();
        break;
      case "Escape":
        if (document.fullscreenElement) void document.exitFullscreen();
        else if (panel) panel = null;
        else go("#/room");
        break;
      case "Enter":
        panel = "chat";
        setTimeout(() => chatInput?.focus(), 0);
        break;
      case "n":
      case "MediaTrackNext":
        session?.skip(true);
        break;
      case "b":
      case "MediaTrackPrevious":
        session?.skip(false);
        break;
      case "MediaPlayPause":
        togglePlay();
        break;
      case "h":
        controlsShown = !controlsShown;
        break;
      case "F5":
        void screenshot(true);
        break;
      case "F6":
        void screenshot(false);
        break;
      case "p":
        void pictureInPicture();
        break;
      case "s":
        if (!skipPrompt) return;
        skip.skipNow();
        break;
      default:
        return;
    }
    event.preventDefault();
  }

  /** The browser's own picture-in-picture: the canvas mirrored into a video element. */
  let pipVideo: HTMLVideoElement | null = null;
  async function pictureInPicture() {
    if (document.pictureInPictureElement) {
      await document.exitPictureInPicture();
      return;
    }
    if (!("pictureInPictureEnabled" in document) || !document.pictureInPictureEnabled) {
      session?.postLocal("This browser has no picture-in-picture", true);
      return;
    }
    pipVideo ??= Object.assign(document.createElement("video"), { muted: true, playsInline: true });
    pipVideo.srcObject = videoCanvas.captureStream();
    await pipVideo.play();
    await pipVideo.requestPictureInPicture().catch(() => session?.postLocal("Picture-in-picture didn't open", true));
  }
</script>

<svelte:window onkeydown={onKey} />

<section class="player" class:hidden={!visible}>
  <!-- The keys work everywhere on this screen (onKey); a click on the picture plays or pauses, as in the apps. -->
  <!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
  <div
    class="stage"
    bind:this={stage}
    role="region"
    aria-label="Video"
    onpointermove={poke}
    onclick={(e) => {
      if (e.target === e.currentTarget || (e.target as HTMLElement).tagName === "CANVAS") togglePlay();
    }}
    ondblclick={(e) => {
      const box = stage.getBoundingClientRect();
      const x = (e.clientX - box.left) / box.width;
      if (x < 0.3) seekBy(-seekStep);
      else if (x > 0.7) seekBy(seekStep);
      else void toggleFullscreen();
    }}
    ondragover={(e) => e.preventDefault()}
    ondrop={(e) => {
      e.preventDefault();
      const file = e.dataTransfer?.files?.[0];
      if (file && session) void session.playLocal(file, inRoom);
    }}
  >
    <canvas bind:this={videoCanvas} class="video"></canvas>
    <canvas bind:this={subtitleCanvas} class="subs"></canvas>
    <canvas bind:this={pictureSubtitleCanvas} class="subs"></canvas>

    {#if roomStatusShown && room}
      <button
        class="room-status"
        class:pill={$settings.playback.labelBackground}
        data-testid={voiceMicLive ? "status_mic_live" : "room_status"}
        onclick={() => (panel = panel === "room" ? null : "room")}
      >
        {#if inRoom}
          <span class="name"><span class="dot"></span>{ManagedRooms.label(room.room)}</span>
          <span class="count"><Icon name="groups" size={14} />{room.users.length} watching</span>
          <span class="count"><Icon name="check" size={14} />{readyCount} ready</span>
          {#if voiceMicLive}<span class="status-mic-ring" style={`--mic-ring:${0.35 + 0.55 * voiceMicLevel}`} aria-hidden="true"></span>{/if}
        {:else}
          <span class="name"><span class="dot wait"></span>{room.status === "DISCONNECTED" ? "Not in a room" : "Connecting…"}</span>
        {/if}
      </button>
    {/if}

    {#if s && showSpectrum(s.loaded, !!s.video, s.audioTrack != null)}
      <div class="audio-backdrop">
        <canvas bind:this={vizCanvas} class="viz"></canvas>
        <div class="audio-art">
          {#if s.coverUrl}
            <img src={s.coverUrl} alt="" />
          {:else}
            <Icon name="audiotrack" size={72} />
          {/if}
        </div>
        <div class="audio-meta">
          <h2>{shownTitle(s.mediaTitle || session?.nowPlaying.value?.title || s.name)}</h2>
          {#if s.mediaArtist}
            <p>{s.mediaArtist}</p>
          {:else if session?.nowPlaying.value?.episode?.seriesName}
            <p class="dim">{session.nowPlaying.value.episode.seriesName}</p>
          {/if}
        </div>
      </div>
    {/if}

    {#if !s?.loaded && status.kind === "idle"}
      <div class="empty">
        <p>Nothing playing.</p>
        <label class="button">
          Open a file
          <input type="file" accept="video/*,audio/*,.mkv,.avi,.ts,.m2ts,.webm,.mp3,.flac,.aac,.m4a,.ogg,.opus,.wav" onchange={(e) => pickFile(e, false)} hidden />
        </label>
        <p class="dim small">Or drop one here. {inRoom ? "It becomes the room's selection." : "Join a room to watch together."}</p>
      </div>
    {/if}

    {#if status.kind === "loading" || status.kind === "resolving" || s?.buffering}
      <div class="chip top-left">Loading…</div>
    {/if}

    {#if status.kind === "notFound" || status.kind === "failed"}
      <div class="sheet" role="alert">
        <h2>{status.kind === "notFound" ? "Couldn't find this file" : "Couldn't play this file"}</h2>
        <p class="mono">{status.fileName}</p>
        <p class="dim">{status.reason}</p>
        <div class="row">
          {#if status.kind === "failed"}<button class="button" onclick={() => session?.retryFailed()}>Try again</button>{/if}
          <label class="button" class:quiet={status.kind === "failed"}>
            Pick file
            <input type="file" accept="video/*,audio/*,.mkv,.avi,.ts,.m2ts,.webm,.mp3,.flac,.aac,.m4a,.ogg,.opus,.wav" onchange={(e) => pickFile(e, true)} hidden />
          </label>
          {#if status.kind === "notFound"}<button class="button quiet" onclick={() => go("#/search")}>Search servers</button>{/if}
          <button class="button quiet" onclick={() => session?.dismissStatus()}>Close</button>
        </div>
      </div>
    {/if}

    {#if status.kind === "untrusted"}
      <div class="sheet" role="alert">
        <h2>Open this link?</h2>
        <p class="mono">{status.url}</p>
        <p class="dim">The room picked a link that isn't on a trusted domain.</p>
        <div class="row">
          <button class="button" onclick={() => session?.playUntrusted(false)}>Open</button>
          {#if status.domain}
            <button class="button quiet" onclick={() => session?.playUntrusted(true)}>Always trust {status.domain}</button>
          {/if}
          <button class="button quiet" onclick={() => session?.dismissStatus()}>Not now</button>
        </div>
      </div>
    {/if}

    {#if speakingNames.length > 0}
      <div class="voice-speaking" data-testid="voice_speaking_overlay">
        {#each speakingNames as name (name)}
          <div class="voice-speaking-row" data-testid={`voice_speaking_${name}`}>
            <span class="voice-speaking-dot" aria-hidden="true"></span>
            <span>{name}</span>
          </div>
        {/each}
      </div>
    {/if}

    {#if skipPrompt}
      <button class="skip" onclick={() => skip.skipNow()}>
        <span class="skip-icon"><Icon name="skip_next" size={22} /></span>{skipPrompt.label}<kbd>S</kbd>
      </button>
    {/if}

    {#if malNotice}
      <div class="mal-note" class:question={isQuestion(malNotice)}>
        <span>{malNotice.text}</span>
        {#if malNotice.undo}<button class="link-light" onclick={() => malNotice?.undo?.()}>Undo</button>{/if}
        {#if malNotice.confirm}<button class="link-light" onclick={() => malNotice?.confirm?.()}>Update</button>{/if}
        {#if malNotice.pick}<button class="link-light" onclick={() => (panel = "mal")}>Pick the entry</button>{/if}
      </div>
    {/if}

    {#if seekNote}
      <div class="note">{seekNote}</div>
    {/if}

    {#if toast}
      <div class="toast" class:error={toast.isError}>
        {#if toast.from}<b>{toast.from}:</b>{/if}
        {toast.text}
      </div>
    {/if}

    {#if s?.loaded}
      <div class="controls" class:shown={controlsShown || s.paused || panel !== null} class:labelled={$settings.playback.playerLabels}>
        <div class="top">
          <button class="tool" onclick={() => go(inRoom ? "#/room" : "#/")} aria-label="Back" title="Back"><Icon name="arrow_back" size={24} /></button>
          <span class="title">{shownTitle(s.name)}</span>
          <button class="tool" onclick={pictureInPicture} aria-label="Picture-in-picture (P)" title="Picture-in-picture (P)"><Icon name="picture_in_picture_alt" size={24} /><span class="tool-label">Picture-in-picture</span></button>
          <button class="tool" onclick={toggleFullscreen} aria-label="Full screen (F)" title="Full screen (F)"><Icon name={fullscreen ? "fullscreen_exit" : "fullscreen"} size={24} /><span class="tool-label">{fullscreen ? "Exit full screen" : "Full screen"}</span></button>
        </div>

        <div class="center">
          <button class="round" onclick={() => session?.skip(false)} disabled={!session || session.skipTarget(false) === null} aria-label="Previous entry (B)" title="Previous entry (B)"><Icon name="skip_previous" size={30} /></button>
          <button class="round" onclick={() => seekBy(-seekStep)} aria-label="Back {seekStep} seconds" title="Back {seekStep} seconds"><Icon name={stepIcons[0]} size={30} /></button>
          <button class="round big" onclick={togglePlay} aria-label={s.paused ? "Play" : "Pause"}><Icon name={s.paused ? "play_arrow" : "pause"} size={40} /></button>
          <button class="round" onclick={() => seekBy(seekStep)} aria-label="Forward {seekStep} seconds" title="Forward {seekStep} seconds"><Icon name={stepIcons[1]} size={30} /></button>
          <button class="round" onclick={() => session?.skip(true)} disabled={!session || session.skipTarget(true) === null} aria-label="Next entry (N)" title="Next entry (N)"><Icon name="skip_next" size={30} /></button>
        </div>

        <div class="bottom">
          <div
            class="track"
            role="slider"
            tabindex="-1"
            aria-label="Position"
            aria-valuemin="0"
            aria-valuemax={s.duration}
            aria-valuenow={s.position}
            onpointermove={(e) => {
              hover = { x: e.offsetX, time: trackTime(e, e.currentTarget) };
              requestPreview(dragging ?? hover.time);
            }}
            onpointerleave={() => {
              hover = null;
              if (dragging === null) hidePreview();
            }}
            onpointerdown={(e) => {
              e.currentTarget.setPointerCapture(e.pointerId);
              dragging = trackTime(e, e.currentTarget);
            }}
            onpointerup={(e) => {
              if (dragging !== null) {
                const to = trackTime(e, e.currentTarget);
                player?.seek(to);
                const fileName = session?.nowPlaying.value?.fileName ?? s?.name;
                if (fileName && to > 0) saveSeekPosition(fileName, to);
              }
              dragging = null;
              if (!hover) hidePreview();
            }}
          >
            <div class="fill" style="width: {((dragging ?? s.position) / (s.duration || 1)) * 100}%"></div>
            {#each segments as seg (seg.kind + seg.start)}
              <span class="part" style="left: {(seg.start / (s.duration || 1)) * 100}%; width: {((seg.end - seg.start) / (s.duration || 1)) * 100}%" title={seg.kind === "opening" ? "Opening" : "Ending"}></span>
            {/each}
            {#each chapterBoundaries(s.chapters, s.duration) as mark (`${mark.time}:${mark.label}`)}
              <span class="mark" style="left: {(mark.time / s.duration) * 100}%" title={mark.label}></span>
            {/each}
            {#if hover || dragging !== null}
              {@const at = dragging ?? hover!.time}
              {@const chapter = chapterName(at)}
              <span class="hover-time" style="left: {hover?.x ?? 0}px">
                <canvas bind:this={preview} class="preview" class:shown={previewShown}></canvas>
                {#if chapter}<span class="hover-chapter">{chapter}</span>{/if}
                {formatTime(at)}
              </span>
            {/if}
          </div>
          <div class="row">
            <span class="mono time" class:pill={$settings.playback.labelBackground}>{formatTime(dragging ?? s.position)} / {formatTime(s.duration)}{#if chapterName(dragging ?? s.position)}<span class="playing-chapter">{chapterName(dragging ?? s.position)}</span>{/if}</span>
            <button class="tool" onclick={() => player?.setVolume(s?.volume ?? 1, !s?.muted)} aria-label={s.muted ? "Unmute (M)" : "Mute (M)"} title={s.muted ? "Unmute (M)" : "Mute (M)"}>
              <Icon name={s.muted || s.volume === 0 ? "volume_off" : "volume_up"} size={22} />
            </button>
            <input
              class="volume"
              type="range"
              min="0"
              max="1"
              step="0.05"
              value={s.muted ? 0 : s.volume}
              oninput={(e) => player?.setVolume(Number((e.target as HTMLInputElement).value), false)}
              aria-label="Volume"
            />
            {#if inRoom}
              <button
                class="tool icon-only"
                class:ready={room?.isReady}
                data-testid="player_ready"
                onclick={() => session?.toggleReady()}
                aria-label={room?.isReady ? "Ready (click to unready)" : "Not ready (click to ready)"}
                title={room?.isReady ? "Ready (click to unready)" : "Not ready (click to ready)"}
              >
                <Icon name={room?.isReady ? "check_circle" : "check_circle_outline"} size={24} />
              </button>
            {/if}
            {#if voiceShowMic}
              <button
                class="tool icon-only mic-activity"
                class:live={voiceMicLive}
                data-testid="player_mic_toggle"
                style={voiceMicLive && voiceMicLevel > 0.02
                  ? `--mic-ring:${0.35 + 0.55 * voiceMicLevel}; --mic-scale:${0.72 + 0.28 * voiceMicLevel}`
                  : undefined}
                onclick={() => {
                  const ui = session?.voice.ui.value;
                  if (ui?.showMic) session?.voice.setSelfMuted(!ui.selfMuted);
                }}
                aria-label={voiceSelfMuted ? "Unmute mic (Ctrl+M)" : "Mute mic (Ctrl+M)"}
                title={voiceSelfMuted ? "Unmute mic (Ctrl+M)" : "Mute mic (Ctrl+M)"}
              >
                <Icon name={voiceSelfMuted || !voiceMicLive ? "mic_off" : "mic"} size={24} />
              </button>
            {/if}
            {#if voiceAvailable}
              <button
                class="tool icon-only"
                class:in-voice={voiceMembershipIsLeave}
                data-testid={voiceMembershipIsLeave ? "player_voice_leave" : "player_voice_join"}
                onclick={() => (voiceMembershipIsLeave ? session?.voice.leave() : session?.voice.join())}
                aria-label={voiceMembershipIsLeave ? "Leave voice" : "Join voice"}
                title={voiceMembershipIsLeave ? "Leave voice" : "Join voice"}
              >
                <Icon name={voiceMembershipIsLeave ? "headset" : "headset_off"} size={24} />
              </button>
            {/if}
            <span class="spacer"></span>
            <button class="tool" onclick={() => screenshot(true)} aria-label="Screenshot (F5)" title="Screenshot (F5; F6 without subtitles)"><Icon name="photo_camera" size={22} /><span class="tool-label">Screenshot</span></button>
            {#each PANELS as p (p.key)}
              <button class="tool" class:on={panel === p.key} onclick={() => (panel = panel === p.key ? null : p.key)} title={p.label}>
                <Icon name={p.icon} size={22} /><span class="tool-label">{p.label}</span>
              </button>
            {/each}
          </div>
        </div>
      </div>
    {/if}

    {#if panel}
      <aside class="side">
        <header>
          <h2>{{ playlist: "Playlist", room: "Room", chat: "Chat", audio: "Audio", subtitles: "Subtitles", mal: "MyAnimeList" }[panel]}</h2>
          <button class="tool" onclick={() => (panel = null)} aria-label="Close" title="Close"><Icon name="close" size={22} /></button>
        </header>
        {#if panel === "playlist"}
          <PlaylistPanel />
        {:else if panel === "room"}
          <PeoplePanel />
        {:else if panel === "chat"}
          <ChatPanel bind:input={chatInput} />
        {:else if panel === "mal"}
          {#if mal.client.configured && anilist.client.configured}
            <div class="tracker-tabs">
              <button class:on={trackerTab === "mal"} onclick={() => (trackerTab = "mal")}><Icon name="myanimelist" size={16} />MyAnimeList</button>
              <button class:on={trackerTab === "anilist"} onclick={() => (trackerTab = "anilist")}><Icon name="anilist" size={16} />AniList</button>
            </div>
          {/if}
          {#if trackerTab === "anilist" && anilist.client.configured}
            <AniListPanel />
          {:else}
            <MalPanel />
          {/if}
        {:else if panel === "audio" && s}
          <ul class="tracks">
            {#each s.audioTracks as t (t.id)}
              <li><button class:on={s.audioTrack === t.id} onclick={() => player?.selectAudio(t.id)}>{t.label}</button></li>
            {/each}
          </ul>
        {:else if panel === "subtitles" && s}
          {#if searchingOnlineSubs && $settings.playback.onlineSubtitlesSearch}
            <SubtitleSearchPanel onBack={() => (searchingOnlineSubs = false)} onAttached={() => (searchingOnlineSubs = false)} />
          {:else}
            <ul class="tracks">
              <li>
                <button
                  data-testid="player_ass_override"
                  onclick={() => {
                    const order: AssOverride[] = ["off", "position", "style", "both"];
                    const current = $settings.playback.subtitleOverride;
                    const next = order[(Math.max(0, order.indexOf(current)) + 1) % order.length];
                    const track = s?.subtitleTrack;
                    changeSettings((x) => ({ ...x, playback: { ...x.playback, subtitleOverride: next } }));
                    if (track !== undefined && track !== null) void player?.selectSubtitle(track);
                  }}
                >
                  ASS override: {{ off: "Off", position: "Position", style: "Style", both: "Position and style" }[$settings.playback.subtitleOverride]}
                </button>
              </li>
              <li><button class:on={s.subtitleTrack === null} onclick={() => player?.selectSubtitle(null)}>Off</button></li>
              {#each s.subtitleTracks as t (t.id)}
                <li>
                  <button class:on={s.subtitleTrack === t.id} disabled={!t.playable} onclick={() => player?.selectSubtitle(t.id)}>
                    {t.label}{t.playable ? "" : " (not yet)"}
                  </button>
                </li>
              {/each}
              <li>
                <button onclick={() => subtitleFile?.click()}>Open subtitle file</button>
                <input
                  bind:this={subtitleFile}
                  type="file"
                  accept=".srt,.ass,.ssa,.vtt,text/vtt,application/x-subrip"
                  hidden
                  onchange={(event) => void pickedSubtitle(event)}
                />
              </li>
              {#if $settings.playback.onlineSubtitlesSearch}
                <li>
                  <button data-testid="subtitles_search_online" onclick={() => (searchingOnlineSubs = true)}>Search online subtitles…</button>
                </li>
              {/if}
            </ul>
          {/if}
        {/if}
      </aside>
    {/if}
  </div>
  {#if room && inRoom && followsOperators(room)}
    <p class="dim small operators">Only the room's operators control playback here.</p>
  {/if}
</section>

<style>
  /* What's written straight on the video stays white on see-through black, in every theme. */
  .player {
    --on-video: #fff;
    height: 100%;
    display: flex;
    flex-direction: column;
    background: #000;
    color: var(--on-video);
  }
  .hidden {
    display: none;
  }
  .stage {
    position: relative;
    flex: 1;
    min-height: 240px;
    overflow: hidden;
    user-select: none;
  }
  .stage canvas {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
  }
  .subs {
    pointer-events: none;
  }
  .empty {
    color: var(--on-video);
  }
  .empty,
  .sheet {
    position: absolute;
    inset: 0;
    display: grid;
    place-content: center;
    justify-items: center;
    gap: 0;
    text-align: center;
    padding: 16px;
  }
  /* The player takes the theme (2.0.3): its sheets and panels are the theme's cards over the video. */
  .sheet {
    background: rgb(0 0 0 / 0.55);
    z-index: 3;
  }
  .sheet > * {
    max-width: 560px;
  }
  .sheet h2 {
    background: var(--surface);
    color: var(--on-surface, var(--text));
    border-radius: 16px 16px 0 0;
    padding: 16px 16px 4px;
    margin: 0;
    width: 100%;
  }
  .sheet > p,
  .sheet > .row {
    background: var(--surface);
    color: var(--on-surface, var(--text));
    margin: 0;
    padding: 8px 16px;
    width: 100%;
  }
  .sheet > .row {
    border-radius: 0 0 16px 16px;
    padding-bottom: 16px;
  }
  .sheet h2 {
    margin: 0;
  }
  .row {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    justify-content: center;
  }
  /* Whole actions move to the next line. A label never breaks mid-word. */
  .sheet .row .button {
    flex: 0 0 auto;
    max-width: 100%;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .small {
    font-size: 14px;
  }
  .tracker-tabs {
    display: flex;
    gap: 8px;
    padding: 4px 16px 12px;
  }
  .tracker-tabs button {
    flex: 1;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: 6px;
    border: 0;
    border-radius: 8px;
    padding: 8px 12px;
    background: var(--surface-high);
    color: var(--on-surface, var(--text));
    cursor: pointer;
    font-size: 13px;
  }
  .tracker-tabs button.on {
    background: var(--accent);
    color: var(--on-accent);
  }
  .chip {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 6px 12px;
    border-radius: 999px;
    background: rgb(0 0 0 / 0.55);
    color: #fff;
    border: 0;
    font-size: 14px;
    cursor: pointer;
  }
  .top-left {
    position: absolute;
    top: 64px;
    left: 16px;
    z-index: 2;
  }
  .note {
    position: absolute;
    top: 45%;
    left: 50%;
    transform: translate(-50%, -50%);
    padding: 8px 16px;
    border-radius: 12px;
    background: rgb(0 0 0 / 0.6);
    font-variant-numeric: tabular-nums;
    z-index: 2;
  }
  .toast {
    position: absolute;
    left: 50%;
    bottom: 120px;
    transform: translateX(-50%);
    max-width: min(90%, 640px);
    padding: 8px 14px;
    border-radius: 12px;
    background: rgb(0 0 0 / 0.7);
    z-index: 4;
  }
  .toast.error {
    border: 1px solid var(--error);
  }
  .controls {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    opacity: 0;
    transition: opacity 0.2s;
    pointer-events: none;
    z-index: 1;
  }
  .controls.shown {
    opacity: 1;
  }
  .controls.shown > * {
    pointer-events: auto;
  }
  .top {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px 16px;
    background: linear-gradient(rgb(0 0 0 / 0.8), transparent);
  }
  .title {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .center {
    display: flex;
    gap: 16px;
    justify-content: center;
    align-items: center;
    pointer-events: none !important;
  }
  .center > * {
    pointer-events: auto;
  }
  .round {
    width: 56px;
    height: 56px;
    border-radius: 50%;
    border: 0;
    display: inline-grid;
    place-items: center;
    background: rgb(0 0 0 / 0.45);
    color: #fff;
    font-size: 22px;
    cursor: pointer;
  }
  .round.big {
    width: 72px;
    height: 72px;
    font-size: 28px;
  }
  .round:disabled {
    opacity: 0.35;
    cursor: default;
  }
  .bottom {
    padding: 8px 16px 12px;
    background: linear-gradient(transparent, rgb(0 0 0 / 0.9));
    display: grid;
    gap: 6px;
  }
  .bottom .row {
    justify-content: flex-start;
  }
  .track {
    position: relative;
    height: 22px;
    cursor: pointer;
    touch-action: none;
  }
  .track::before,
  .fill {
    content: "";
    position: absolute;
    left: 0;
    top: 8px;
    height: 6px;
    border-radius: 3px;
  }
  .track::before {
    right: 0;
    background: rgb(255 255 255 / 0.2);
  }
  .fill {
    background: var(--accent);
  }
  /* The Skip button stays in one place just above the controls, whether they show or not (1.9.6). */
  .skip {
    position: absolute;
    right: 24px;
    bottom: 110px;
    z-index: 3;
    display: inline-flex;
    align-items: center;
    gap: 10px;
    padding: 10px 16px;
    border-radius: 12px;
    border: 1px solid rgb(255 255 255 / 0.15);
    background: rgb(20 20 24 / 0.72);
    backdrop-filter: blur(10px);
    color: #fff;
    font-weight: 600;
    cursor: pointer;
  }
  .skip-icon {
    color: var(--accent);
    display: inline-flex;
  }
  .skip kbd {
    font: 12px ui-monospace, monospace;
    padding: 1px 6px;
    border-radius: 5px;
    border: 1px solid rgb(255 255 255 / 0.35);
    border-bottom-width: 2px;
  }
  /* MyAnimeList's brief note: two seconds, one line, in the corner (1.8.9). */
  .mal-note {
    position: absolute;
    top: 64px;
    right: 16px;
    z-index: 4;
    display: flex;
    gap: 10px;
    align-items: center;
    padding: 6px 12px;
    border-radius: 10px;
    background: rgb(0 0 0 / 0.7);
    color: #fff;
    font-size: 14px;
  }
  .mal-note.question {
    border: 1px solid var(--accent);
  }
  .link-light {
    background: none;
    border: 0;
    color: var(--accent);
    cursor: pointer;
    font-weight: 600;
  }
  .part {
    position: absolute;
    top: 8px;
    height: 6px;
    background: rgb(255 255 255 / 0.45);
    border-radius: 3px;
  }
  .mark {
    position: absolute;
    top: 5px;
    width: 2px;
    height: 12px;
    background: #fff;
    box-shadow: 0 0 0 1px #101418;
    pointer-events: none;
  }
  .hover-chapter,
  .playing-chapter {
    max-width: 28ch;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .playing-chapter {
    margin-left: 8px;
  }
  .preview {
    display: none;
    width: 160px;
    border-radius: 6px;
    margin-bottom: 4px;
  }
  .preview.shown {
    display: block;
  }
  .hover-time {
    position: absolute;
    bottom: 24px;
    display: grid;
    justify-items: center;
    transform: translateX(-50%);
    padding: 2px 8px;
    border-radius: 6px;
    background: rgb(0 0 0 / 0.8);
    font-size: 13px;
    font-variant-numeric: tabular-nums;
    pointer-events: none;
  }
  .time {
    font-size: 14px;
    min-width: 14ch;
    text-shadow: 0 1px 4px rgb(0 0 0 / 0.85);
  }
  .time.pill {
    text-shadow: none;
    background: rgb(0 0 0 / 0.55);
    border-radius: 6px;
    padding: 2px 8px;
  }
  .room-status {
    position: absolute;
    top: 16px;
    right: 16px;
    z-index: 3;
    display: inline-flex;
    align-items: center;
    gap: 10px;
    max-width: min(92%, 520px);
    border: 0;
    background: none;
    color: #fff;
    font-size: 14px;
    text-shadow: 0 1px 4px rgb(0 0 0 / 0.85);
    cursor: pointer;
  }
  .room-status.pill {
    text-shadow: none;
    background: rgb(0 0 0 / 0.55);
    border-radius: 999px;
    padding: 4px 12px;
  }
  .room-status .name,
  .room-status .count {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    min-width: 0;
  }
  .room-status .name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .room-status .count {
    flex: none;
    padding: 2px 8px;
    border-radius: 999px;
    background: rgb(255 255 255 / 0.16);
  }
  .room-status .dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--ready);
    flex: none;
  }
  .room-status .dot.wait {
    background: var(--not-ready);
  }
  .volume {
    width: 90px;
    accent-color: var(--accent);
  }
  .spacer {
    flex: 1;
  }
  .tool {
    background: none;
    border: 0;
    color: #fff;
    padding: 6px 8px;
    border-radius: 8px;
    cursor: pointer;
    font-size: 14px;
    display: inline-flex;
    align-items: center;
    gap: 6px;
  }
  .tool.icon-only {
    min-width: 40px;
    min-height: 40px;
    justify-content: center;
    padding: 8px;
  }
  .tool.icon-only.ready,
  .tool.icon-only.live {
    color: var(--ready);
  }
  .tool.icon-only.mic-activity.live {
    position: relative;
  }
  .tool.icon-only.mic-activity.live::after {
    content: "";
    position: absolute;
    inset: 4px;
    border-radius: 50%;
    border: 2px solid color-mix(in srgb, var(--ready) calc(var(--mic-ring, 0) * 100%), transparent);
    transform: scale(var(--mic-scale, 0.72));
    pointer-events: none;
  }
  .status-mic-ring {
    display: inline-block;
    width: 10px;
    height: 10px;
    margin-left: 6px;
    vertical-align: middle;
    border-radius: 50%;
    border: 1.5px solid color-mix(in srgb, var(--ready) calc(var(--mic-ring, 0.5) * 100%), transparent);
  }
  .voice-speaking {
    position: absolute;
    left: 12px;
    top: 56px;
    z-index: 3;
    display: flex;
    flex-direction: column;
    gap: 6px;
    padding: 8px 10px;
    border-radius: 10px;
    background: rgb(0 0 0 / 0.45);
    color: #fff;
    font-size: 13px;
    pointer-events: none;
  }
  .voice-speaking-row {
    display: flex;
    align-items: center;
    gap: 8px;
  }
  .voice-speaking-dot {
    width: 8px;
    height: 8px;
    border-radius: 50%;
    background: var(--accent, #6cf);
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--accent, #6cf) 35%, transparent);
  }
  .tool.icon-only:not(.ready):not(.live):not(.in-voice) {
    color: rgb(255 255 255 / 0.72);
  }
  /* The buttons' names show beside their icons when Settings > Playback says so; otherwise only screen readers get them. */
  .controls:not(.labelled) .tool-label {
    position: absolute;
    width: 1px;
    height: 1px;
    overflow: hidden;
    clip-path: inset(50%);
  }
  /* On a phone the top bar keeps its room for the title. */
  @media (max-width: 699px) {
    .top .tool-label {
      position: absolute;
      width: 1px;
      height: 1px;
      overflow: hidden;
      clip-path: inset(50%);
    }
  }
  .tool.on,
  .tool:hover {
    background: rgb(255 255 255 / 0.12);
  }
  .side {
    position: absolute;
    top: 0;
    right: 0;
    bottom: 0;
    width: min(380px, 92%);
    background: var(--surface);
    color: var(--on-surface, var(--text));
    display: flex;
    flex-direction: column;
    z-index: 5;
    box-shadow: -8px 0 24px rgb(0 0 0 / 0.4);
  }
  .side :global(.dim),
  .sheet :global(.dim) {
    color: var(--on-surface-dim, var(--text-dim));
  }
  .side header {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 12px 16px;
  }
  .side h2 {
    margin: 0;
    font-size: 17px;
  }
  .side .tool {
    color: var(--text);
  }
  .tracks {
    list-style: none;
    margin: 0;
    padding: 0 8px;
    overflow: auto;
  }
  .tracks button {
    width: 100%;
    text-align: left;
    background: none;
    border: 0;
    padding: 10px 12px;
    border-radius: 10px;
    cursor: pointer;
  }
  .tracks button.on {
    background: var(--surface-high);
    color: var(--accent);
  }
  .operators {
    margin: 4px 16px;
  }
  .audio-backdrop {
    position: absolute;
    inset: 0;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 20px;
    background: radial-gradient(circle at center, #1a2433 0%, #000 72%);
    pointer-events: none;
    z-index: 1;
  }
  .viz {
    position: absolute;
    inset: 0;
    width: 100%;
    height: 100%;
  }
  .audio-art img {
    width: 100%;
    height: 100%;
    object-fit: cover;
    border-radius: 20px;
  }
  .audio-art,
  .audio-meta {
    position: relative;
    z-index: 1;
  }
  .audio-art {
    width: 140px;
    height: 140px;
    border-radius: 20px;
    background: var(--surface);
    display: grid;
    place-items: center;
    color: var(--accent);
    box-shadow: 0 8px 32px rgba(0, 0, 0, 0.5);
  }
  .audio-meta {
    text-align: center;
    max-width: 80%;
  }
  .audio-meta h2 {
    margin: 0;
    font-size: 20px;
    color: var(--text);
  }
  .audio-meta p {
    margin: 4px 0 0;
    font-size: 14px;
    color: var(--text-dim);
  }
</style>
