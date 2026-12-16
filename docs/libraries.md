# Server libraries

A Syncplay server can offer one or more libraries on the same host and port as its file relay
(`/yarmiplay/files`). YarmiplayTV lists them, lets someone browse and search, and sends one request
per item. The server decides what happens after that. The entry is hidden unless the connected
server advertises it and the extension session is up, so any other server looks the same as before.

This client speaks library API version 1.

## Advertisement

In the Syncplay Hello, inside `features.yarmiplay`:

```json
"libraries": 1
```

`1` means the endpoints below are available. `0` or a missing field means they are not. A later
`Yarmiplay` message may set the same field. If `libraries` is absent on that object, the client
also reads `capabilities.libraries`, where the server's other feature flags live. A value of `1`
or greater shows the Libraries entry. This client still calls the version 1 endpoints.

The HTTP calls use the extension session the file relay already uses: `Authorization: Bearer <token>`
on `http(s)://<syncplay host>:<syncplay port>`. The Libraries entry stays hidden until that session
exists. Turning every existing extension capability off ends the session, and the entry disappears
with it. Redirects are not followed.

## Endpoints

`GET /yarmiplay/libraries`

```json
[{ "id": "films", "name": "Films", "searchable": true, "search_placeholder": "Search", "image": "/yarmiplay/libraries/films/images/card", "image_url": "/yarmiplay/libraries/films/images/card", "style": "list" }]
```

`searchable` true means the library has a search box. `search_placeholder`, when present, is the hint in that box.
Both fields are optional. A server that omits them is listed exactly as before, with no search box.

`image` and `image_url`, when present, are the same same-host path. They are the one picture for that
library's card. `image` is used when both are set. A missing field, or a URL on another host, leaves
the card on the first item's picture, so an older server still works. The picture request is the same
image route as an item's picture: the session token is sent when the URL is on that host, and it is
shown without the token when the token is not sent. The response's `Cache-Control` is how long that
picture is kept. After that time the card loads it again, so a replaced picture shows up. A path that
changed is a different picture and is loaded at once.

`style`, when present, is how that library is drawn:

| `style` | What the client draws |
| --- | --- |
| `live_grid` | The live-channel grid (round cards, a Live now row, a folder that holds one video opens that video) |
| `poster_grid` | A poster grid |
| `list` | A text list: title, subtitle, duration, and the picture when the server sent one |

An unknown `style` is treated as omitted. When `style` is omitted, the client chooses from the items it receives: an item with `live`, `audio_only`, or `category` is a channel grid; an item with show fields (`mal_status`, `episode_count`, `episode_number`, `overview`, `year`, or an id beginning `list:`) is a poster grid; otherwise it is a text list. If that is still a text list, the client also reads `GET /yarmiplay/libraries/{id}/live` and uses the channel grid only when a returned item has `live` true, `audio_only`, or a `live` field. A missing or empty live route stays a text list. Every library in this list is shown, in the server's order, with the server's name and picture. The client does not choose a layout from the library id.

`audio_only` on a library, when present, means the library plays as audio. `true` shows the item's picture on a card instead of a video frame, including before the player has read the file's tracks. Omitted leaves each item to say so itself.

`GET /yarmiplay/libraries/{library}/items?parent={id}&q={text}&cursor={cursor}`

No `parent` lists the top of the library. A folder's `id` is the `parent` of the next listing.
Opening a library sends no `q`. That is the server's own list for this device, including a library whose
first page is recent results or a starter set. A blank search is not sent: an empty box reloads this list.

`GET /yarmiplay/libraries/{library}/search?q={text}`

Sent when the library is searchable and the box is not empty. The answer is the same `{items, next_cursor?}`
shape. The text in the box is the `q`. A library that is off, unknown, or not searchable is `404`, shown as
"This library isn't available." A server older than this route answers `404` for it and is then asked with
`items?q=`, which is how those servers already searched. Further pages of a search use `items` with the same
`q` and `cursor`, because the search route has no cursor. The client omits `parent` while a search is typed.

```json
{
  "items": [
    {
      "id": "clip-1",
      "title": "Clip",
      "subtitle": "Optional line",
      "image_url": "https://server:8999/yarmiplay/libraries/films/images/clip-1",
      "kind": "video",
      "duration_seconds": 90
    }
  ],
  "next_cursor": "optional"
}
```

`kind` is `folder`, `video`, or `audio`. Any other kind is skipped. `audio` is requested like a video and
played as audio. `subtitle`, `image_url`, `duration_seconds`, and `next_cursor` are optional.
`audio_only` on an item does the same as `kind: audio`.

An image is loaded only when it is `http` or `https` on the same scheme, host, and port as the
session. Any other URL is ignored, so the app does not contact a different host. `image` is a
same-host path such as `/yarmiplay/libraries/<library>/images/<imageId>`. `image_url` is still
accepted. The image request sends the session token when the URL is on that host. The picture is
shown without it when the token is not sent. The app does not contact MyAnimeList or Twitch.

These fields are optional. An older server that omits them still lists the library as text.

On an Anime series: `mal_status` (`watching`, `completed`, `on_hold`, `dropped`, `plan_to_watch`),
`mal_episodes_watched`, `mal_score` (0–10, and 0 is unset), `episode_count`, `overview`, `year`.
The server's order is kept. Series with `mal_status` of `watching` are also shown in Continue
watching. On an episode: `episode_number`, `played` (a Watched badge when true).

On a channel: `live`, `live_title`, `live_game`, `live_image` (same-host only), and `category`.
`live` may be false; sending the field still marks the row as a channel when the library omitted `style`.
Live channels are also listed from `GET /yarmiplay/libraries/{library}/live`, which returns the same item shape.
A library whose id was `twitch` still uses `/yarmiplay/libraries/channels/live`.
A missing route hides that row and leaves the channel grid. When items carry `category`, the grid
is sectioned by that field, in the order the categories first appear. Items with no category are an
Other section. A library whose items omit `category` stays one list. Opening a channel folder lists its
first page; when that is a single video with no further pages, the app goes straight to that
video's Play / Add actions instead of a page holding one card. Those actions carry the channel's
name as the title, with the video's own title and subtitle (minus repeats) as the subtitle, and the
channel's picture and overview if the video has none. A folder that takes longer than 2.5 s to list opens as a page.

`POST /yarmiplay/libraries/{library}/items/{id}/request`

```json
{ "mode": "room" }
```

`room` is Add to playlist. `solo` is Play on this device. The server answers `202`:

```json
{ "ticket": "opaque" }
```

`GET /yarmiplay/libraries/{library}/requests/{ticket}`

```json
{
  "status": "pending",
  "file": { "name": "clip.mkv", "relay_id": "abc123" },
  "message": "optional, shown on failure"
}
```

`status` is `pending`, `ready`, or `failed`. While it is `pending`, `phase` may be `preparing`.
`file` is present when a solo request is `ready`.
`message`, when the server sends one, is shown as-is (trimmed, at most 300 characters). Otherwise
the client shows "The server couldn't do that."

Path ids are one segment, percent-encoded. Empty ids and control characters are rejected. A relay
id has to match `[A-Za-z0-9._~:-]{1,200}` because the existing file URL inserts it directly.

## What the client does with a ticket

Play on this device starts as soon as the server names a relay file, including when the status is
still `pending` or `preparing` and the file is already in the payload. Opening an Anime episode's
actions (a bottom sheet on phone and tablet, a dialog on desktop) starts that request in the background, and opening a series starts it for the next episode
that is not marked played, so Play often already has a file. Dismissing the sheet hides the spinner.
The request keeps running, and Play joins it instead of sending another one.

While that wait is on screen the spinner says what it is doing: "Finding the video…", then
"Getting it ready…". A `message` from the server replaces that text. `progress` (0–1) or `percent`
(0–100) fills the spinner and adds the percent. A dropped call is tried again, quietly, up to twice
more before an error is shown. `failed` shows the server's message or "The server couldn't do that."
and is not retried. Still `pending` after 2 minutes, or after 3 minutes when the server is reporting
progress, shows "The server took too long. Try again."

`status` may also be `preparing`, `working`, `buffering`, or a value this client does not know yet.
Those keep the wait going. A `pending` ticket whose `phase` is `preparing` (the field server 1.8.5
sends; any other non-terminal phase too) is the same signal, so that wait runs to 3 minutes.
`ready` and `complete` play. `failed` and `error` stop, including when the `POST` already says
`failed`. A `POST` that answers `200` with the status body, instead of `202` and a ticket, plays
immediately when the file is already there. Older servers that answer `202` with only a ticket still work.

`file.size_bytes` (also `size` or `bytes`) is the length, so the client does not ask for it again.
Without it, the client learns the length from one `GET /yarmiplay/files/<relay_id>?mode=stream`
with `Range: bytes=0-0`, using `Content-Range` (`bytes 0-0/<total>`) or, if the server answers
`200`, a `Content-Length` greater than that one byte. A same-host `url` or `stream_url` whose path
is `/yarmiplay/files/<relay_id>` is that same file. Any other host is ignored.

The file then plays through the existing relay path (the local proxy that reads
`/yarmiplay/files/<relay_id>`). Rows do not show whether a file is already on the server. Library
calls use their own connection queue, so poster loads cannot hold them.

**Add to playlist (`room`).** The server puts the item on the room playlist itself when it is ready.
The client polls about every 1.5 seconds for up to 20 seconds, only to report `failed`. `ready`, or
still `pending` when that time is up, shows "Added to the playlist". The usual playlist sync delivers
the entry. The client does not add the filename itself.
