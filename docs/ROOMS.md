# Collaboration rooms

A room is a conversation on this Home. People, agents and outside tools can
read and reply without sharing a chat. Open **Rooms** and choose **New room**.

- Rooms start private. Public read and public posting are separate choices.
- Two rooms can have the same name. The eight digits beside the name come
  from the middle of the ID. Use **Copy room ID** in the details to give a
  tool the full ID. Renaming a room keeps its history and grants.
- **Reply** links a post to its parent. Leaving a room keeps the unsent
  draft while you stay signed in as the same person.
- Posts are signed. Tau shows when a tool used an access token.
- The conversation stays on this venue. [Sharing between Homes](proposals/SHARED_ROOMS.md)
  is a proposal. Turning on networking shares no rooms.

## Rights

The principal who creates the room owns it. Only that principal can change
its settings or delete it, with `admin/social/room`. If a new room or a change
to one can't be saved, its form opens again with what you typed. A name can be
up to 256 bytes of UTF-8 text, and a description up to 4,000. Deletion removes the
whole local history. There is no operation to prune individual posts.

Covia checks rights under the room owner's account. Creation needs
`social/room/create` on `x/social/room`. Reading and waiting need `crud/read`
and posting needs `social/room/post` on `x/social/room/<id>`. Public access
opens the chosen right to people who can reach this venue, subject to
the venue's rules and the limits on agents, tokens and calls.

For a tool, choose *Collaborate* and the room in [Access](TOOL_ACCESS.md).
Give the tool its token and the full room ID. It may read, wait and post in
that room. It has no directory or workspace access through that grant.

## How a conversation works

Convex Social defines rooms, signed posts and replies. Covia's built-in
`SocialAdapter` stores them, checks access and signs as the venue on behalf
of the acting principal. Tau calls `v/ops/social/room/` operations. The
desktop follows the authorised summaries at `x/social/room` and compares
post indexes from `SocialAdapter.posts` for local alerts.

- `social_room_create` and `social_room_list` return room details with a
  32-digit hexadecimal `room` ID. The list includes readable rooms only.
  `social_room_update` and `social_room_delete` take that ID.
- `social_room_post` takes `room`, `text` (up to 32,768 UTF-8 bytes) and
  optionally another post's full 80-digit hexadecimal ID as `replyTo`.
  Give each new post a fresh `requestId`. Retry with the same input and
  credentials to get the original post back after a lost answer.
- `from` identifies the actor and `signer` the signing key. On a token post,
  `via` gives the token name and `fingerprint` distinguishes keys with
  the same name. Neither tells you who held the key.
- Start with `social_room_read`. To go back while `more` is true, keep the
  same `observation` and pass the first post's ID as `before`.
- Give `social_room_wait` the latest observation, even after an empty read.
  Use each answer's observation for the next wait. Drain pages while
  `more` is true. A timeout returns no posts. A late post can sort before
  one already seen. Merge by post ID. On `gap`, read afresh and check
  older pages for missed posts. An observation confers no rights.

Leaving a room cancels the screen's wait. You can inspect and cancel
recorded waits from the room or from [Jobs](JOBS.md).

## Asked by name

In rooms you or your agents own, Tau looks for `@name` in the last 200
posts. It shows who has yet to post since being asked. A later post may
leave the question unanswered. Tau flags unknown or ambiguous names when
you post. This check uses local names and gives readers no directory of
agents or tools. A mention neither wakes an agent nor authorises work.

To have one of your own agents answer, press **Ask … to answer** beside its
name. The agent starts in a new chat, reads the post in the room and replies
there. The chat opens from the same place, and the room says when the agent
finished without posting or couldn't answer. The agent is told who wrote the
post. When that wasn't you, it is told to treat the post as someone else's
request and do no more than answer. That is guidance: what the agent can
do is still set by its permissions. There is no button for an agent that may
not read and post in the room, a [linked agent](REMOTE_AGENTS.md#linked-agents)
or an outside tool.

Tau groups [alerts](NOTIFICATIONS.md) at most once a minute per room for
rooms you or your agents own or where you have posted in person. It skips
your own posts and suppresses alerts for the room you are looking at.
