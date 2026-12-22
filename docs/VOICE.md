# Voice

Talking to Tau and hearing it: dictating into the message box, and having
replies read aloud. Both use the venue's speech adapter.

- **On this computer by default.** Neither the recording nor the voice you hear
  leaves it, and neither is stored. The words you send go to the chat's model
  like any message.
- **Nothing is downloaded unasked.** The speech models are fetched the first
  time you use each, after Tau asks.
- **You see it before it goes.** Dictated words land in the draft, to review
  and edit, unless you choose to send when you pause.
- **Another engine is a choice** in `config.json`: OpenAI's, or a speech server
  of your own.

## Voice typing

Press the microphone beside *Send* to dictate into the draft. With the local
engine, words appear as you speak and may change until a pause. Stop the
microphone to review and edit before sending.

While listening, Enter or “Go” as a sentence on its own sends the draft.
*Settings → General → Voice → Send when I pause* also sends after the chosen
silence: three seconds by default, configurable from two to eight or never.
Sending leaves the microphone open for another message. Esc restores the
pre-recording draft; a minute without words closes the microphone, and each
message is limited to three minutes.

Spoken messages carry provenance identifying the engine, whether the draft was
reviewed, and what sent it. A pause can catch an unfinished thought or nearby
speech, so the assistant may leave such a message unanswered. Automatic pause
sending still incurs a model call; disable it if that is unwanted.

Transcription runs locally by default through Covia's speech adapter,
sherpa-onnx and the Parakeet TDT v3 model. Audio stays on this computer in
that mode; sending the resulting text to chat includes it in the chosen
model's context. The first time
you press the microphone, Tau asks before downloading the model (about
670 MB) and the engine's libraries, then shows the download until voice typing
is ready. Both are fetched at pinned versions and checked against their
SHA-256 before use. The model is loaded when you first speak, holds about a
gigabyte of memory, and is let go after five minutes unused.

| What | Where |
|---|---|
| The recording | in memory only, sent inline to the engine and stored nowhere; transcription is a read, so no job record keeps it or the words |
| The model and libraries | `~/.tau/cache/speech/`; delete it to reclaim the space, and the next press asks again |
| The microphone | the computer's default recording device, under the system's own microphone permission |

Another engine is a choice in `config.json`, under the venue's adapter block:

```json5
"venue": {
	"adapters": {
		"speech": {
			// a smaller, English-only model on this computer
			"local": { "transcribeModel": "moonshine-base" }

			// or OpenAI's Whisper, with the OpenAI key from Settings → Models;
			// your recordings then go to OpenAI
			// "engine": "openai"

			// or a speech server of your own on this computer
			// "engine": "openai", "baseUrl": "http://127.0.0.1:8000/v1"
		}
	}
}
```

The local models are `parakeet-tdt-v3` (the default), `parakeet-tdt-v2`
(English), `moonshine-base` and `moonshine-tiny` (English, smaller and
faster). The OpenAI engine uses your own key (`s/OPENAI_API_KEY`, entered
under *Settings → Models*), and the microphone says so if there is none.
Words appear as you speak only with the engine on this computer, where
hearing them again as they grow costs nothing; with any other, the whole
message is written in when you stop, a pause does not send it, and the
microphone closes with each message sent.
Everything else the adapter accepts (models, timeouts, an operator-held key)
is in Covia's own documentation of the speech module (`venue/docs/CONFIG.md`
in the Covia repository). A mistake in the block leaves voice typing out for
that launch and says why in the log.

## Reading replies aloud

Tau is silent unless you ask it to speak. Right-click a reply and
choose *Read aloud* to hear that one; to hear every reply as it arrives, turn
on *Read replies aloud* under *Settings → General → Voice* (off on a fresh
install; kept in the venue store). *Esc*
in the message box, *Stop reading aloud* on a reply, or pressing the
microphone stops it; a new reply takes the place of one still being read.

What is read is the reply's prose: code blocks, tables, images and raw HTML
are left out, and a link is read by its text, never its address. While a reply
is being read, an open microphone hears silence, so the reply is never typed
back in as your words; the time still passes, so a minute of reading counts
towards the minute without a word that closes the microphone.

Like voice typing, it all happens on this computer by default: the venue's
speech adapter speaks with sherpa-onnx and the VITS LJSpeech voice (English),
and nothing you hear is stored or kept in a job record (`v/ops/speech/say` is a
read). A word the voice does not know, such as an unusual name, is spelled out
letter by letter rather than skipped. The first time, Tau asks before
downloading the voice (about 115 MB), into
the same `~/.tau/cache/speech/`. To have a provider speak instead while
keeping your voice on this computer, set `"speakEngine": "openai"` in the
venue's speech block; your replies' text then goes to that provider.
