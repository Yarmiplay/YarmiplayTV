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
[{ "id": "films", "name": "Films", "searchable": true }]
```

`GET /yarmiplay/libraries/{library}/items?parent={id}&q={text}&cursor={cursor}`

No `parent` lists the top of the library. A folder's `id` is the `parent` of the next listing.
`q` is sent only when the library is searchable. The client omits `parent` while a search is typed.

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

`kind` is `folder` or `video`. Other kinds are skipped. `subtitle`, `image_url`, `duration_seconds`,
and `next_cursor` are optional.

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

On a channel: `live`, `live_title`, `live_game`, `live_image` (same-host only). Live channels are
also listed from `GET /yarmiplay/libraries/channels/live`, which returns the same item shape.
A missing route hides that row and leaves the channel grid.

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

`status` is `pending`, `ready`, or `failed`. `file` is present when a solo request is `ready`.
`message`, when the server sends one, is shown as-is (trimmed, at most 300 characters). Otherwise
the client shows "The server couldn't do that."

Path ids are one segment, percent-encoded. Empty ids and control characters are rejected. A relay
id has to match `[A-Za-z0-9._~:-]{1,200}` because the existing file URL inserts it directly.

## What the client does with a ticket

While a request is in flight the screen shows only a spinner and "Please wait". Leaving the screen
cancels the poll.

**Add to playlist (`room`).** The server puts the item on the room playlist itself when it is ready.
The client polls about every 1.5 seconds for up to 20 seconds, only to report `failed`. `ready`, or
still `pending` when that time is up, shows "Added to the playlist". The usual playlist sync delivers
the entry. The client does not add the filename itself.

**Play (`solo`).** The client polls about every 1.5 seconds for up to 90 seconds. `failed` shows the
server's message or "The server couldn't do that." Still `pending` at the deadline shows "The server
took too long. Try again." `ready` plays the relay file on this device and does not change the room's
playlist selection.

The ready payload names the file but not its length. The client learns the length from one
`GET /yarmiplay/files/<relay_id>?mode=stream` with `Range: bytes=0-0`, using `Content-Range`
(`bytes 0-0/<total>`) or, if the server answers `200`, a `Content-Length` greater than that one byte.
It then plays the file through the existing relay path (the local proxy that reads
`/yarmiplay/files/<relay_id>`). Rows do not show whether a file is already on the server, and there
is no progress for the request beyond "Please wait".
