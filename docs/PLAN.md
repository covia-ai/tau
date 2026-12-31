# The Tau plan

The paid plan Covia sells: models included through the plan service, beside
your own keys. This page says how Tau signs up, signs in, and behaves when the
service refuses or can't be reached.

- **Off by default.** Tau shows nothing of the plan and never contacts the
  service until [`plan.enabled`](CONFIGURATION.md#plan) is true. With it on and
  no plan linked, it still makes no call until you start a sign-up.
- **You sign in as yourself.** Tau writes its own short-lived sign-in, signed
  with the Home's key; the service hands out no key. What a copied one could do
  is in [SECURITY.md](SECURITY.md).
- **The service decides.** It enforces every limit; what Tau shows is the last
  status it read.
- **Apart from the treasury.** The plan is bought from Covia. The owner's own
  budgets and coins are in [TREASURY.md](TREASURY.md).

## Signing up and linking

- **Sign-up.** Settings → Plan → **Get …** tells the service which identity is
  signing up (your Agent ID) and opens the service's sign-up page, which shows
  the same six-character code and fingerprint as Tau. Payment happens in the
  browser; no card detail reaches Tau. Tau checks every three seconds, for
  up to fifteen minutes, and the page says so while the service cannot be
  reached. When Tau stops waiting (the code expired, or the fifteen minutes
  passed) it never says what was charged: a checkout stays open at the
  service for thirty minutes after its code expires and can still be paid,
  so Tau looks once for a plan (as **I already have a plan** does) and links
  it if there is one. With none, it says how to finish linking if you paid.
- **I already have a plan** asks the service for this identity's plan (after a
  reinstall, say) and links it. An ended plan counts as none. **Unlink this
  computer** deletes the stored token and tells the service nothing. If the
  service has no plan for this identity, the computer is unlinked and
  Settings → Plan says why.

## Signing in

- **Tokens Tau writes.** Tau signs in to the plan service with identity tokens
  it writes itself: short notes signed with the Home's key that say who you are,
  that they are for this service alone, what they may be used for (their
  scope), and when they stop working. The service issues and keeps none.
  - *For model calls*, one token with the scope `model/use`, kept as the
    encrypted secret `TAU_PLAN_TOKEN`. It can't read the plan, change a limit
    or open billing. It never appears in the configuration or the prefs.
  - *For the plan itself* (the sign-up, the status, the settings, billing), a
    token with the scope `plan/manage` written for each request, good for five
    minutes and never stored.
- **How long the model token lasts.** A day, or less if you choose so under
  *Settings → Plan → Details → Sign-in lasts* (1 to 24 hours, kept in the
  prefs as `plan.tokenHours`). The service refuses one that lasts longer than
  a day. Tau looks every minute, and writes the next token once less than a
  quarter of the time is left, with no network call. No token can be
  cancelled: a copy works until it ends, and a shorter choice applies to the
  tokens written after it.
- **When the service refuses a token** (it ran out while the computer slept,
  or this computer's clock is wrong), the refusal says how to write one it
  accepts, and Tau follows it once: it takes the time and the longest lifetime
  from the refusal, never another audience or scope. Its own calls are then
  sent again by themselves. A model call shows a card saying to send the
  message again, and leaves no Inbox notice. The clock difference is kept in
  the prefs as `plan.clockAhead`, in seconds. If the new token is refused as
  well, Tau says the service doesn't accept this computer's sign-in, and the
  plan stays linked.

## What the plan page shows

*Settings → Plan* draws the last status the service sent (`PlanStatus`, `GET
/v1/plan`): what is used this month and today, as percentages. When the
service is still finding out what some calls cost, one more line says how much
is set aside for them (`monthCheckingPercent` and `dayCheckingPercent`). It
counts towards the limits beside what is used, and what a call didn't cost
comes back once its cost is known. The line is left out under 1%, and with a
service that doesn't send it.

## Included models

Included models are named `v/models/included/<vendor>/<model>`. An
agent on one runs through `v/ops/langchain/openrouter` with `url` set to
`{url}/v1/tau` (the service's route for Tau) and `apiKey` set to `s/TAU_PLAN_TOKEN`, so every request passes
the service's checks. Choosing any other model clears that `url` and token
from the agent. The model picker lists them as their own entry, *Included
with your plan*, in its provider list; *Settings → Models* gives them a
group of that name below your own providers, with one choice in force
across the two, and no key field for an included model. *New agent* offers
them too while a plan is linked and working, and its note then says the
agent uses a model included with your plan; so does *Change model* on an
agent. Without a working plan
*Settings → Models* shows one row in the group that opens Settings → Plan,
and the two forms offer none.

## The Plan page

- **What is kept locally.** The model token (encrypted) and the last plan
  status, in `prefs.properties`, to draw the screen offline. The status is
  display only: the service enforces every limit. When the service is out of reach, busy,
  or at fault, Settings → Plan shows the cached status as offline.
- **Settings → Plan keeps itself current.** While the page is on screen it
  reads the plan at once and every ten seconds, so a change made in the
  browser (a cancel, a card fixed, a plan paid for) shows by itself; a read
  that finds nothing new, or finds the service still out of reach or busy,
  redraws nothing. An ended plan says the day it
  ended, from the service's `endedAt`; from a service without it, the
  period's end once that has passed, and otherwise no date.
- **Settings → Plan after a failure** says which it was, by status and
  code: out of reach, busy, a fault on the service, or a sign-in the service
  refuses even after Tau renewed it. A past-due plan beyond its grace, or with
  no date, reads as paused. The operator's stop switch has its own line. **Manage
  billing** that cannot open says so in Tau, in Settings and on the card,
  and never falls back to the site's account page; a sign-up that cannot
  reach the service says so instead of opening the site.

## When a request fails

- **Refusals.** A request the plan refuses (limit reached, model not
  included, plan paused, plan ended, or no plan for this identity) is
  refused before anything is sent to the model, and the chat says so with a next step. The card is drawn
  from the plan's status as Tau last read it and drawn again when the
  service's fresh status comes back. Today's limit resets at 00:00 UTC, shown
  as a time today or tomorrow where you are; **Raise today's limit** is
  offered only when today's limit is set below the default, and once raised
  the card says to send the message again. An ended plan offers **Get …**
  and your own keys, never billing. The operator's stop switch (the
  service's `serviceStopped`) has its own card with only your own keys, so
  it never reads as a billing problem. An included model on a computer that is
  not linked says so and offers **Link again**.
- **The provider's own account.** When the provider refuses the service's
  own account, the service answers `503 plan_upstream_unavailable`, never
  charged, and the card says the problem is on Covia's side. On an included
  model Tau never uses the key or credit wording for a failure with no plan
  code: a provider `401` or `402` gets the same card. A moderation refusal or
  a context that is too long keeps the chat's usual problem.
- **A busy or unreachable service.** A busy service answers `429
  plan_rate_limited`, also before anything is sent, and the chat shows a
  card saying the service is busy and to try again in a moment; `402` stays
  for billing. A fault in the service (`plan_unavailable`) gets a card that
  makes no claim about what was sent, since it may come after forwarding.
  When Tau cannot connect to the service at all on an included model, a
  card says so; the same failure on your own OpenRouter key keeps the
  chat's usual problem. A reply that did not come in time on an included
  model gets the fault's card, since a connect timeout and a reply that
  never came read the same. When the connection drops part way, the card says
  that the message may still count towards the plan. Whether the chat is on an included model is
  read from the open chat's agent. Each card offers your own keys as the
  next step.
- **Something not available with included models.** The service refuses it
  before it is sent (`plan_bad_request`): a file, audio or video, or a setting
  such as web search. The card says so.
- **The same call twice.** Tau has a card each for `plan_call_running` and
  `plan_call_already_charged`, with which a service can refuse a call it has
  seen before rather than charge it twice. That needs an id on each call. Tau
  sends none: Covia makes the calls, and can't add one yet
  ([covia#896](https://github.com/covia-ai/covia/issues/896)).
- **Answers.** Each answer from the service, headers and body, has to come
  within twenty seconds, and Tau reads at most a megabyte of it. A late
  answer counts as the service being unreachable; a longer one is an answer
  Tau can't read.
