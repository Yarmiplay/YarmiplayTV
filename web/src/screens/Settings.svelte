<script lang="ts">
  import buildInfo from "virtual:build-info";
  import { changeSettings, go, library, route, session, settings, version } from "../app/context";
  import { keepsFolders, type MediaFolder } from "../lib/local/library";
  import { UnpauseMode } from "../lib/syncplay/models";
  import { SUBTITLE_LANGUAGES } from "../lib/subtitles/search";
  import { problemReportUrl } from "../lib/ui/problemReport";
  import { THEME_NOTE, THEMES } from "../lib/ui/theme";
  import { listInputDevices, listOutputDevices, supportsSinkId } from "../lib/voice/devices";
  import type { VoiceAudioDevice } from "../lib/voice/engine";
  import Icon from "../components/Icon.svelte";

  /**
   * Settings in categories (MobileSettings.kt): a list of pages on phones, the categories beside their settings on
   * wide windows. What browsers can't do (download folders, hardware decoding, updates) isn't here.
   */
  const CATEGORIES = [
    { key: "appearance", label: "Appearance", icon: "palette" },
    { key: "media", label: "Media", icon: "video_library" },
    { key: "anime", label: "Anime lists", icon: "fact_check" },
    { key: "syncing", label: "Syncing", icon: "sync" },
    { key: "voice", label: "Voice", icon: "mic" },
    { key: "playback", label: "Playback", icon: "tune" },
    { key: "whatsnew", label: "What's new", icon: "new_releases" },
    { key: "about", label: "About", icon: "info" },
  ] as const;

  /** Links from before MyAnimeList and AniList shared the Anime lists page still open it. */
  const current = $derived.by(() => {
    const key = $route.split("/")[2] ?? "";
    return key === "myanimelist" || key === "anilist" ? "anime" : key;
  });
  let wide = $state(matchMedia("(min-width: 840px)").matches);
  $effect(() => {
    const query = matchMedia("(min-width: 840px)");
    const changed = () => (wide = query.matches);
    query.addEventListener("change", changed);
    return () => query.removeEventListener("change", changed);
  });
  const shown = $derived(current || (wide ? "appearance" : ""));

  let folders: MediaFolder[] = $state(library.mediaFolders);
  $effect(() => library.subscribe(() => (folders = [...library.mediaFolders])));

  let voiceInputs: VoiceAudioDevice[] = $state([{ id: "", label: "System default", isDefault: true }]);
  let voiceOutputs: VoiceAudioDevice[] = $state([{ id: "", label: "System default", isDefault: true }]);
  let sinkSupported = $state(supportsSinkId());

  async function refreshVoiceDevices() {
    try {
      voiceInputs = await listInputDevices();
      voiceOutputs = await listOutputDevices();
      sinkSupported = supportsSinkId();
    } catch {
      /* ignore */
    }
  }

  $effect(() => {
    if (shown !== "syncing") return;
    void refreshVoiceDevices();
    const id = setInterval(() => void refreshVoiceDevices(), 2000);
    const onChange = () => void refreshVoiceDevices();
    navigator.mediaDevices?.addEventListener?.("devicechange", onChange);
    return () => {
      clearInterval(id);
      navigator.mediaDevices?.removeEventListener?.("devicechange", onChange);
    };
  });

  const set = changeSettings;
  const s = $derived($settings);

  async function addFolder() {
    try {
      await library.addFolder();
    } catch {
      // Picker closed.
    }
  }

  function folderFiles(event: Event) {
    const files = [...((event.target as HTMLInputElement).files ?? [])];
    (event.target as HTMLInputElement).value = "";
    if (files.length) void library.addFolderFiles(files);
  }
</script>

<main class="settings" class:wide>
  {#if wide || !shown}
    <nav aria-label="Settings categories">
      <h1>Settings</h1>
      {#each CATEGORIES as c (c.key)}
        <a href="#/settings/{c.key}" class:on={shown === c.key}><Icon name={c.icon} size={22} /><span class="grow">{c.label}</span>{#if !wide}<Icon name="chevron_right" size={20} />{/if}</a>
      {/each}
    </nav>
  {/if}

  {#if shown}
    <section class="page">
      {#if !wide}<button class="back" onclick={() => go("#/settings")}><Icon name="arrow_back" size={20} />Settings</button>{/if}

      {#if shown === "appearance"}
        <h2>Appearance</h2>
        <div class="card group">
          {#each THEMES as t (t.key)}
            <label class="radio">
              <input type="radio" name="theme" checked={s.theme === t.key} onchange={() => set((x) => ({ ...x, theme: t.key }))} />
              <span><b>{t.label}</b><br /><span class="dim">{t.description}</span></span>
            </label>
          {/each}
          <p class="dim small">{THEME_NOTE}</p>
        </div>
      {:else if shown === "media"}
        <h2>Media</h2>
        <div class="card group">
          <h3>Media servers</h3>
          <p class="dim small">Jellyfin and Plex: browse and search them, and a room's entries are found on them.</p>
          <a class="button quiet" href="#/servers"><Icon name="dns" size={18} />Media servers</a>
          <label class="switch">
            <input type="checkbox" checked={s.addSharedServers} onchange={(e) => set((x) => ({ ...x, addSharedServers: (e.target as HTMLInputElement).checked }))} />
            <span>Add media servers shared by Syncplay hosts<br /><span class="dim small">When a YarmiplayServerTV host shares their Jellyfin, sign in to it automatically</span></span>
          </label>
        </div>
        <div class="card group">
          <h3>Media folders</h3>
          <p class="dim small">Videos in them are found by their names when a room plays them, like the desktop Syncplay client's media directories.</p>
          {#each folders as f, i (f.name + i)}
            <div class="row">
              <span class="grow">{f.name}{f.readable ? "" : " (needs your permission again)"}</span>
              <button class="link" onclick={() => library.removeFolder(i)} aria-label="Remove {f.name}" title="Remove"><Icon name="delete" size={20} /></button>
            </div>
          {/each}
          {#if folders.some((f) => !f.readable)}
            <button class="button quiet" onclick={() => library.allowAgain()}><Icon name="lock" size={18} />Allow access again</button>
          {/if}
          {#if keepsFolders()}
            <button class="button quiet" onclick={addFolder}><Icon name="create_new_folder" size={18} />Add a media folder</button>
          {:else}
            <label class="button quiet">
              <Icon name="create_new_folder" size={18} />Add a media folder (for this visit)
              <input type="file" webkitdirectory multiple onchange={folderFiles} hidden />
            </label>
            <p class="dim small">This browser can't keep folders between visits; Chrome and Edge can.</p>
          {/if}
        </div>
        <div class="card group">
          <label class="switch">
            <input type="checkbox" checked={s.shareFiles} onchange={(e) => set((x) => ({ ...x, shareFiles: (e.target as HTMLInputElement).checked }))} />
            Share my files with the room (YarmiplayServerTV's file relay)
          </label>
          <h3>Pre-download playlist</h3>
          <label class="switch" data-testid="toggle_predownload_wifi">
            <input type="checkbox" checked={s.preDownloadPlaylistWifi} onchange={(e) => set((x) => ({ ...x, preDownloadPlaylistWifi: (e.target as HTMLInputElement).checked }))} />
            <span>Pre-download playlist on Wi-Fi / Ethernet<br /><span class="dim small">Quietly cache upcoming room playlist items in the background; always pauses for the video you're watching</span></span>
          </label>
          <label class="switch" data-testid="toggle_predownload_mobile">
            <input type="checkbox" checked={s.preDownloadPlaylistMobile} onchange={(e) => set((x) => ({ ...x, preDownloadPlaylistMobile: (e.target as HTMLInputElement).checked }))} />
            <span>Pre-download playlist on mobile data<br /><span class="dim small">Allow background pre-downloading over metered connections</span></span>
          </label>
          {#if s.preDownloadPlaylistWifi || s.preDownloadPlaylistMobile}
            <label data-testid="predownload_cache_limit">
              Pre-download cache limit
              <select value={String(s.preDownloadCacheGb)} onchange={(e) => set((x) => ({ ...x, preDownloadCacheGb: Number((e.target as HTMLSelectElement).value) }))}>
                <option value="1">1 GB</option>
                <option value="2">2 GB (Default)</option>
                <option value="4">4 GB</option>
              </select>
            </label>
          {/if}
        </div>
      {:else if shown === "syncing"}
        <h2>Syncing</h2>
        <div class="card group">
          <label>
            When you unpause
            <select
              value={s.sync.unpauseMode}
              onchange={(e) => set((x) => ({ ...x, sync: { ...x.sync, unpauseMode: (e.target as HTMLSelectElement).value as UnpauseMode } }))}
            >
              <option value={UnpauseMode.IF_OTHERS_READY}>Play if everyone else is ready</option>
              <option value={UnpauseMode.IF_ALREADY_READY}>Mark me ready first, play the second time</option>
              <option value={UnpauseMode.ALWAYS}>Always play</option>
            </select>
          </label>
          <label class="switch"><input type="checkbox" checked={s.sync.rewindOnDesync} onchange={(e) => set((x) => ({ ...x, sync: { ...x.sync, rewindOnDesync: (e.target as HTMLInputElement).checked } }))} /> Rewind when ahead of the room</label>
          <label class="switch"><input type="checkbox" checked={s.sync.slowOnDesync} onchange={(e) => set((x) => ({ ...x, sync: { ...x.sync, slowOnDesync: (e.target as HTMLInputElement).checked } }))} /> Slow down to 0.95× to catch up</label>
          <label class="switch"><input type="checkbox" checked={s.sync.readyAtStart} onchange={(e) => set((x) => ({ ...x, sync: { ...x.sync, readyAtStart: (e.target as HTMLInputElement).checked } }))} /> Ready when joining</label>
          <label class="switch"><input type="checkbox" checked={s.autoReady} onchange={(e) => set((x) => ({ ...x, autoReady: (e.target as HTMLInputElement).checked }))} /> Ready once the room's entry has loaded</label>
          <label class="switch"><input type="checkbox" checked={s.autosavePlaylists} onchange={(e) => set((x) => ({ ...x, autosavePlaylists: (e.target as HTMLInputElement).checked }))} /> Remember room playlists</label>
          <label class="switch"><input type="checkbox" checked={s.showChat} onchange={(e) => set((x) => ({ ...x, showChat: (e.target as HTMLInputElement).checked }))} /> Show chat</label>
          {#if s.showChat}
            <label class="switch"><input type="checkbox" checked={s.chatOnVideo} onchange={(e) => set((x) => ({ ...x, chatOnVideo: (e.target as HTMLInputElement).checked }))} /> Chat on the video</label>
          {/if}
          <label>
            Device name (what the host sees)
            <input value={s.deviceName} maxlength="60" onchange={(e) => set((x) => ({ ...x, deviceName: (e.target as HTMLInputElement).value.trim() || x.deviceName }))} />
          </label>
        </div>
      {:else if shown === "voice"}
        <h2>Voice</h2>
        <div class="card group">
          <label class="switch" data-testid="toggle_voice_chat">
            <input
              type="checkbox"
              checked={s.voiceChat}
              onchange={(e) => set((x) => ({ ...x, voiceChat: (e.target as HTMLInputElement).checked }))}
            />
            Enable voice<br /><span class="dim small">Talk in rooms on a YarmiplayServerTV server that has voice on; off fully disables voice (no join, mic, sounds, or voice UI)</span>
          </label>
          {#if s.voiceChat}
            <label class="switch" data-testid="toggle_voice_auto_join">
              <input
                type="checkbox"
                checked={s.voiceAutoJoin}
                onchange={(e) => set((x) => ({ ...x, voiceAutoJoin: (e.target as HTMLInputElement).checked }))}
              />
              Auto-join voice<br /><span class="dim small">Join voice automatically when you enter a room that has it; off shows Join voice until you tap it</span>
            </label>
            <label class="switch" data-testid="toggle_voice_wait_to_join_empty_room">
              <input
                type="checkbox"
                checked={s.voiceWaitToJoinEmptyRoom}
                onchange={(e) => set((x) => ({ ...x, voiceWaitToJoinEmptyRoom: (e.target as HTMLInputElement).checked }))}
              />
              Wait for others<br /><span class="dim small">In an empty room, wait until someone else joins before connecting to voice</span>
            </label>
            <label class="switch" data-testid="toggle_voice_noise_suppression">
              <input
                type="checkbox"
                checked={s.voiceNoiseSuppression}
                onchange={(e) => set((x) => ({ ...x, voiceNoiseSuppression: (e.target as HTMLInputElement).checked }))}
              />
              Noise suppression<br /><span class="dim small">Cut background noise on your mic (browser WebRTC noiseSuppression). Applies on the next mic open</span>
            </label>
            <label class="switch" data-testid="toggle_voice_auto_mute_playing">
              <input
                type="checkbox"
                checked={s.voiceAutoMuteWhenPlaying}
                onchange={(e) => set((x) => ({ ...x, voiceAutoMuteWhenPlaying: (e.target as HTMLInputElement).checked }))}
              />
              Auto-mute when playing<br /><span class="dim small">Mute your mic when playback starts or resumes</span>
            </label>
            <label class="switch" data-testid="toggle_voice_auto_unmute_paused">
              <input
                type="checkbox"
                checked={s.voiceAutoUnmuteWhenPaused}
                onchange={(e) => set((x) => ({ ...x, voiceAutoUnmuteWhenPaused: (e.target as HTMLInputElement).checked }))}
              />
              Auto-unmute when paused<br /><span class="dim small">Unmute when playback pauses, only if auto-mute muted you — never overrides a mute you set yourself</span>
            </label>
            <label data-testid="voice_input_device">
              Microphone
              <select
                value={s.voiceInputDeviceId}
                onchange={(e) => set((x) => ({ ...x, voiceInputDeviceId: (e.target as HTMLSelectElement).value }))}
                onfocus={() => void refreshVoiceDevices()}
              >
                {#each voiceInputs as d (d.id || "default")}
                  <option value={d.id}>{d.label}</option>
                {/each}
              </select>
              <span class="dim small">Uses this browser's enumerateDevices list; changes apply without leaving the room</span>
            </label>
            <label data-testid="voice_output_device">
              Speaker
              <select
                value={s.voiceOutputDeviceId}
                disabled={!sinkSupported && voiceOutputs.length <= 1}
                onchange={(e) => set((x) => ({ ...x, voiceOutputDeviceId: (e.target as HTMLSelectElement).value }))}
                onfocus={() => void refreshVoiceDevices()}
              >
                {#each voiceOutputs as d (d.id || "default")}
                  <option value={d.id}>{d.label}</option>
                {/each}
              </select>
              <span class="dim small">
                {#if sinkSupported}
                  Routes output with setSinkId when this browser supports it
                {:else}
                  This browser has no setSinkId; system default output is used
                {/if}
              </span>
            </label>
            <label data-testid="voice_input_gain">
              Microphone volume
              <input
                type="range"
                min="0"
                max="2"
                step="0.05"
                value={s.voiceInputGain}
                oninput={(e) => set((x) => ({ ...x, voiceInputGain: Number((e.target as HTMLInputElement).value) }))}
              />
            </label>
            <label data-testid="voice_output_gain">
              Voice playback volume
              <input
                type="range"
                min="0"
                max="2"
                step="0.05"
                value={s.voiceOutputGain}
                oninput={(e) => set((x) => ({ ...x, voiceOutputGain: Number((e.target as HTMLInputElement).value) }))}
              />
            </label>
            <label class="switch" data-testid="toggle_voice_join_leave_sounds">
              <input
                type="checkbox"
                checked={s.voiceJoinLeaveSounds}
                onchange={(e) => set((x) => ({ ...x, voiceJoinLeaveSounds: (e.target as HTMLInputElement).checked }))}
              />
              Join and leave sounds
            </label>
            {#if s.voiceJoinLeaveSounds}
              <label data-testid="voice_join_leave_volume">
                Join/leave sound volume
                <input
                  type="range"
                  min="0"
                  max="1"
                  step="0.05"
                  value={s.voiceJoinLeaveVolume}
                  oninput={(e) => set((x) => ({ ...x, voiceJoinLeaveVolume: Number((e.target as HTMLInputElement).value) }))}
                />
              </label>
            {/if}
          {/if}
        </div>
      {:else if shown === "playback"}
        <h2>Playback</h2>
        <div class="card group">
          <label>
            Seek step
            <select value={String(s.playback.seekStepSeconds)} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, seekStepSeconds: Number((e.target as HTMLSelectElement).value) } }))}>
              {#each [5, 10, 15, 30] as step (step)}<option value={String(step)}>{step} seconds</option>{/each}
            </select>
          </label>
          <label class="switch"><input type="checkbox" checked={s.playback.playerLabels} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, playerLabels: (e.target as HTMLInputElement).checked } }))} /> Show names next to the player's buttons</label>
          <label class="switch" data-testid="toggle_room_status"><input type="checkbox" checked={s.playback.showRoomStatus} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, showRoomStatus: (e.target as HTMLInputElement).checked } }))} /> Show room status<br /><span class="dim small">Off by default. On, the room name and how many people are watching and ready appear for a few seconds when that changes</span></label>
          <label class="switch" data-testid="toggle_label_background"><input type="checkbox" checked={s.playback.labelBackground} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, labelBackground: (e.target as HTMLInputElement).checked } }))} /> Clock and status background<br /><span class="dim small">A dark background behind the player clock and the room status. Off leaves the text on the picture</span></label>
          <label class="switch"><input type="checkbox" checked={s.playback.stayConnectedMinimized} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, stayConnectedMinimized: (e.target as HTMLInputElement).checked } }))} /> Stay connected when minimized</label>
          <h3>Openings and endings</h3>
          <label class="switch"><input type="checkbox" checked={s.playback.autoSkipAlone} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, autoSkipAlone: (e.target as HTMLInputElement).checked } }))} /> Skip them by themselves when watching alone (in a room, the room decides)</label>
          <label class="switch"><input type="checkbox" checked={s.playback.showSkipButton} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, showSkipButton: (e.target as HTMLInputElement).checked } }))} /> Show a Skip button for a few seconds as one starts</label>
          <label class="switch"><input type="checkbox" checked={s.playback.detectSkips} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, detectSkips: (e.target as HTMLInputElement).checked } }))} /> Find them by listening when nothing else knows them</label>
          <label class="switch"><input type="checkbox" checked={s.playback.detectOnAnyNetwork} disabled={!s.playback.detectSkips} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, detectOnAnyNetwork: (e.target as HTMLInputElement).checked } }))} /> Also listen to server episodes on mobile data</label>
          <label>
            Audio languages, in order
            <input value={s.playback.audioLanguages} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, audioLanguages: (e.target as HTMLInputElement).value } }))} />
          </label>
          <label>
            Subtitle languages, in order
            <input value={s.playback.subtitleLanguages} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, subtitleLanguages: (e.target as HTMLInputElement).value } }))} />
          </label>
          <label data-testid="subtitle_override">
            ASS override
            <select
              value={s.playback.subtitleOverride}
              onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, subtitleOverride: (e.target as HTMLSelectElement).value as typeof x.playback.subtitleOverride } }))}
            >
              <option value="off">Off</option>
              <option value="position">Position</option>
              <option value="style">Style</option>
              <option value="both">Position and style</option>
            </select>
            <span class="dim small">In the player's Subtitles menu too. Off keeps an ASS or SSA file's position and style.</span>
          </label>
          <h3>Online subtitles</h3>
          <label class="switch" data-testid="toggle_online_subtitles">
            <input type="checkbox" checked={s.playback.onlineSubtitlesSearch} onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, onlineSubtitlesSearch: (e.target as HTMLInputElement).checked } }))} />
            <span>Online subtitles search<br /><span class="dim small">Search OpenSubtitles.com and Subdl from the player's Subtitles menu. Off makes no requests</span></span>
          </label>
          {#if s.playback.onlineSubtitlesSearch}
            <label data-testid="online_subtitles_language">
              Online subtitles language
              <select
                value={s.playback.onlineSubtitlesLanguage || "en"}
                onchange={(e) => set((x) => ({ ...x, playback: { ...x.playback, onlineSubtitlesLanguage: (e.target as HTMLSelectElement).value } }))}
              >
                {#each SUBTITLE_LANGUAGES as lang (lang.code)}
                  <option value={lang.code}>{lang.label}</option>
                {/each}
              </select>
            </label>
          {/if}
        </div>
      {:else if shown === "anime"}
        <h2>Anime lists</h2>
        <div class="card group">
          <p>Keep your MyAnimeList and AniList lists up to date as you watch: use either or both.</p>
          <div class="row">
            <a class="button quiet" href="#/mal"><Icon name="myanimelist" size={18} />MyAnimeList</a>
            <a class="button quiet" href="#/anilist"><Icon name="anilist" size={18} />AniList</a>
          </div>
          <p class="dim small">AniList connects directly from your browser.</p>
          <p class="dim small">
            MyAnimeList and AniList are trademarks of their respective owners. This application is not affiliated with or endorsed by either service.
          </p>
        </div>
      {:else if shown === "whatsnew"}
        <h2>What's new</h2>
        <div class="card group">
          {#each buildInfo.releases as r (r.version)}
            <div class="release">
              <h3>{r.version} <span class="dim small">{r.date}</span></h3>
              <p>{r.text}</p>
            </div>
          {/each}
        </div>
      {:else if shown === "about"}
        <h2>About</h2>
        <div class="card group">
          <p>YarmiplayTV {version} in the browser</p>
          <div class="links">
            <a href="https://tv.yarmiplay.com/manual/" target="_blank" rel="noopener"><Icon name="menu_book" />User manual</a>
            <a href="https://tv.yarmiplay.com/changelog/" target="_blank" rel="noopener"><Icon name="new_releases" />All patch notes</a>
            <a href="https://tv.yarmiplay.com/" target="_blank" rel="noopener"><Icon name="download" />Website and downloads</a>
            <a href="https://tv.yarmiplay.com/privacy/" target="_blank" rel="noopener"><Icon name="shield" />Privacy policy</a>
            <a href="https://tv.yarmiplay.com/terms/" target="_blank" rel="noopener"><Icon name="description" />Community rules</a>
            <a href="https://github.com/Yarmiplay/YarmiplayTV" target="_blank" rel="noopener"><Icon name="code" />Source code</a>
            <a href={problemReportUrl(version, navigator.userAgent, $session?.lastError ?? null)} target="_blank" rel="noopener"><Icon name="bug_report" />Report a problem</a>
            <a href="https://github.com/Yarmiplay/YarmiplayServerTV#readme" target="_blank" rel="noopener"><Icon name="dns" />YarmiplayServerTV</a>
          </div>
          <h3>What's new</h3>
          {#each buildInfo.releases.slice(0, 5) as r (r.version)}
            <p><b>{r.version}</b> <span class="dim small">{r.date}</span><br />{r.text}</p>
          {/each}
          <p class="dim small">
            Plays video with FFmpeg (libav.js, LGPL) and draws subtitles with libass (JASSUB, MIT).
          </p>
          <p class="dim small">
            MyAnimeList and AniList are trademarks of their respective owners. This application is not affiliated with or endorsed by either service.
          </p>
        </div>
      {/if}
    </section>
  {/if}
</main>

<style>
  .settings {
    max-width: 960px;
    margin: 0 auto;
    padding: 16px;
    display: grid;
    gap: 16px;
  }
  .settings.wide {
    grid-template-columns: 220px 1fr;
    align-items: start;
  }
  nav {
    display: grid;
    gap: 4px;
  }
  nav h1 {
    margin: 0 0 8px;
    font-size: 24px;
  }
  nav a {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 10px 12px;
    border-radius: 10px;
    color: var(--on-surface, var(--text));
    text-decoration: none;
    background: var(--surface);
  }
  nav a.on {
    background: var(--surface-high);
    color: var(--accent);
    font-weight: 600;
  }
  .page {
    display: grid;
    gap: 12px;
  }
  h2 {
    margin: 0;
    font-size: 20px;
  }
  h3 {
    margin: 4px 0 0;
    font-size: 16px;
  }
  .group {
    display: grid;
    gap: 12px;
  }
  .group p {
    margin: 0;
  }
  label {
    display: grid;
    gap: 4px;
  }
  label.switch,
  label.radio {
    display: flex;
    gap: 10px;
    align-items: flex-start;
  }
  select,
  input:not([type="checkbox"]):not([type="radio"]) {
    background: var(--surface-high);
    border: 0;
    border-radius: 10px;
    padding: 8px 10px;
  }
  .row {
    display: flex;
    gap: 8px;
    align-items: center;
  }
  .grow {
    flex: 1;
    overflow-wrap: anywhere;
  }
  .small {
    font-size: 13px;
  }
  .link,
  .back {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    background: none;
    border: 0;
    color: var(--accent);
    cursor: pointer;
    padding: 4px;
    justify-self: start;
  }
  .links {
    display: grid;
    gap: 6px;
  }
  .links a {
    display: inline-flex;
    align-items: center;
    gap: 10px;
    justify-self: start;
  }
</style>
