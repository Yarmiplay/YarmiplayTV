<script lang="ts">
  import Icon from "../components/Icon.svelte";
  import { anilist, mal, malClient } from "../app/watching";

  /** MyAnimeList and AniList side by side (MobileAnimeLists.kt), from Home's Anime lists card. */
  let malUser = $state<string | null>(mal.store.settings.value.account?.userName ?? null);
  let anilistUser = $state<string | null>(anilist.settingsStore.value.account?.userName ?? null);
  $effect(() => mal.store.settings.subscribe((s) => (malUser = s.account?.userName ?? null)));
  $effect(() => anilist.settingsStore.subscribe((s) => (anilistUser = s.account?.userName ?? null)));
  const lists = $derived(
    [
      malClient.configured ? { name: "MyAnimeList", href: "#/mal", icon: "myanimelist" as const, user: malUser } : null,
      anilist.client.configured ? { name: "AniList", href: "#/anilist", icon: "anilist" as const, user: anilistUser } : null,
    ].filter((t) => t !== null),
  );
</script>

<main class="anime">
  <h1>Anime lists</h1>
  <p class="dim">Sign in to one or both. Each list you're signed in to follows what you watch, on your own or in a room.</p>
  <div class="lists">
    {#each lists as l (l.name)}
      <a class="card tile" href={l.href}>
        <span class="tile-icon"><Icon name={l.icon} size={22} /></span>
        <span class="text">
          <span class="label">{l.name}{#if l.user}<span class="dot" aria-label="Signed in"></span>{/if}</span>
          <span class="dim">{l.user ? `Signed in as ${l.user} · your list follows what you watch` : "Keep your anime list up to date as you watch"}</span>
        </span>
        <Icon name="chevron_right" size={22} />
      </a>
    {/each}
  </div>
  <p class="dim small">
    MyAnimeList and AniList are trademarks of their respective owners. This application is not affiliated with or endorsed by either service.
  </p>
</main>

<style>
  .anime {
    max-width: 960px;
    margin: 0 auto;
    padding: 16px;
    display: grid;
    gap: 12px;
  }
  h1 {
    margin: 0;
    font-size: 24px;
  }
  p {
    margin: 0;
  }
  .lists {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
    gap: 12px;
  }
  .tile {
    display: flex;
    align-items: center;
    gap: 14px;
    text-decoration: none;
  }
  .tile:hover {
    background: var(--surface-high);
  }
  .tile-icon {
    width: 40px;
    height: 40px;
    flex: none;
    border-radius: 12px;
    display: grid;
    place-items: center;
    color: var(--accent);
    background: color-mix(in srgb, var(--accent) 14%, transparent);
  }
  .text {
    display: grid;
    gap: 2px;
    flex: 1;
    min-width: 0;
  }
  .label {
    font-weight: 600;
    font-size: 17px;
    display: inline-flex;
    align-items: center;
    gap: 8px;
  }
  .dot {
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: var(--ready);
  }
  .dim {
    overflow-wrap: anywhere;
  }
  .small {
    font-size: 13px;
  }
</style>
