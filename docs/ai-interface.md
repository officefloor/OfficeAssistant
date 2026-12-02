# The AI container interface

Every AI image implements the same interface, so OfficeAssistant can drive any of them.
The interface is versioned. This document describes version 1.

The interface is HTTP with JSON.
The AI container listens on port 8080 on the Docker network, at `http://officeassistant-ai:8080`.
Only OfficeAssistant reaches it. The port is never published on the person's computer.

## What the container receives

| Setting | Meaning |
| --- | --- |
| `OFFICEBUILD_MCP_URL` | Address of OfficeBuild's MCP server, which OfficeAssistant contains in its image, such as `http://officeassistant:7879/mcp` |
| `OFFICEASSISTANT_WORK` | The work folder, `/work`, holding one folder for each application |
| `HOME` | The user folder, `/home/assistant`, where the AI keeps its sign in and settings |
| `OFFICEASSISTANT_AI_NAME` | The provider name shown to the person, such as `Claude` |

The image keeps its own sign in state in `HOME`.
OfficeAssistant never receives a token or a password for the AI provider.

## Endpoints

### `GET /api/status`

Answers whether the agent is ready.

```json
{
  "interface": "1",
  "provider": "claude",
  "name": "Claude",
  "ready": true
}
```

A container that is not signed in answers `ready: false`, and gives a sign in address.

```json
{
  "interface": "1",
  "provider": "claude",
  "name": "Claude",
  "ready": false,
  "signIn": "http://officeassistant-ai:8080/signin"
}
```

OfficeAssistant opens the sign in address in its own browser.
The provider's page, and the provider's terms, are between the person and the provider.

### `POST /api/sessions`

Starts a new session, such as when the person opens OfficeAssistant.

Request:

```json
{
  "application": "default"
}
```

Answer `201`:

```json
{
  "id": "session-id"
}
```

### `POST /api/sessions/{id}/messages`

Sends what the person said, or a fixed instruction from a button.

Request:

```json
{
  "text": "I would like a page where customers can book a time."
}
```

Answer `202` with no body.
The agent's answer arrives on the session's events.

### `GET /api/sessions/{id}/events`

Server sent events for the session.
Each event has an `event` name and a JSON `data` object.

| Event | Data | Meaning |
| --- | --- | --- |
| `message` | `{ "text": "..." }` | What the AI says to the person |
| `tool` | `{ "name": "...", "state": "started" }` | The AI started an MCP tool |
| `question` | `{ "id": "...", "text": "...", "options": ["..."] }` | The AI needs the person to choose |
| `done` | `{ "text": "..." }` | The turn is finished |
| `error` | `{ "message": "..." }` | The turn failed |

OfficeAssistant shows `message` and `question` in the conversation.
It never shows a secret.

### `POST /api/sessions/{id}/answers`

Answers a `question` event.

```json
{
  "id": "question-id",
  "answer": "yes"
}
```

Answer `202` with no body.

### `DELETE /api/sessions/{id}`

Ends the session and stops the agent's work.

Answer `204` with no body.

## What the AI may do

The AI container may:

* Read and change the person's applications in the work folder.
* Call OfficeBuild's MCP tools, served from OfficeAssistant's container, to build, test and run them.
* Ask the person questions through the session events.

The AI container may not:

* Publish an application. Deploying is a button the person presses.
* Change OfficeAssistant's settings.
* See a password or a secret. OfficeBuild's tools give the person a page for that.
* Run an MCP server of its own. OfficeBuild provides the MCP server, contained in OfficeAssistant's image.

OfficeAssistant has no MCP server of its own.
It provides the web interface, the typed and voice prompts, and the AI's feedback to the person.

## Adding a provider

A new provider is a new repository, a new Docker image, and an implementation of this interface.
It does not change OfficeAssistant.
OfficeBootstrap starts it by its image name, which comes from the configuration.
