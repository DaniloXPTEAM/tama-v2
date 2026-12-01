# Architecture

This page maps behaviour to source files. Read it before changing the agent loop, adding a tool, or touching anything Sentinel-related.

## One turn

```mermaid
sequenceDiagram
    participant U as You (app / terminal)
    participant A as MuseAgent
    participant L as LLM
    participant S as Sentinel
    participant T as Tool
    U->>A: message
    loop until terminate or max_steps
        A->>L: system prompt + context + tool schemas
        L-->>A: text and/or tool calls
        A->>S: guard(call)
        S->>S: policy → allow / ask / deny
        S-->>U: approval card (if ask)
        U-->>S: decision
        S->>T: execute (vault placeholders resolved)
        T-->>S: result
        S-->>A: redacted result (+ taint bookkeeping, audit)
    end
    A-->>U: final summary
```

`MuseAgent.run()` builds the system prompt once per turn (profile, language rule, relevant memories, active goals), then loops: ask the model, hand each tool call to `Sentinel.guard()`, append results, stop when the model calls `terminate` or replies without tools. Messages that arrive mid-turn (from the app) are folded in before the next model call. Stuck detection fires when the same call repeats without progress; `max_steps` forces a wrap-up.

## Source map

| Area | Files | Notes |
|---|---|---|
| Composition root | `nanomuse/app.py` | `NanoMuseApp` wires settings → LLM, tools, vault, Sentinel, memory, goals, agent |
| Agent loop | `nanomuse/agent/core.py` | prompt assembly, context trimming, stuck detection, session persistence, inbox; optional shared [task budgets](runtime-budgets.md), with logged tool-result shortening |
| Prompts | `nanomuse/prompts.py` | system prompt, language rule and script detection, goal-advance prompt |
| Sentinel | `nanomuse/sentinel/gate.py`, `policy.py`, `audit.py`, `review.py` | guard, decision order, approvals, taint, vault resolution, redaction, JSONL audit; optional background model observations never change execution permissions |
| Vault | `nanomuse/vault/vault.py` | Fernet store, `{{vault:NAME}}` placeholders |
| Tool base | `nanomuse/tools/base.py` | `BaseTool`, `CallAssessment`, `ToolCollection`, `safe_execute` |
| Built-in tools | `nanomuse/tools/files.py`, `shell.py`, `web.py`, `email_tool.py`, `browser.py` + `browser_backends.py` (Playwright on the server or the phone's WebView; see [browser.md](browser.md)), `memory_tools.py`, `goal_tools.py`, `terminate.py` | |
| MCP | `nanomuse/tools/mcp_tools.py` | stdio / streamable HTTP / SSE clients, one `MCPTool` per remote tool; per-tool risk overrides from `MCPServerSettings.tools` |
| On a phone | `nanomuse/runtime.py`, `nanomuse/bridge/` | `device()` reads `NANOMUSE_DEVICE*`; `DEVICE_TOOLS` (the Sentinel defaults of the phone's tools) and `device_mcp_server()` (the app's MCP server as the `device` entry, tools `device__*`); the CLI bridge (`/api/bridge/*`, one-command tokens) behind `nanomuse-device` / `nanomuse-browser` / `nanomuse-open`; see [device.md](device.md), [local-runtime.md](local-runtime.md) |
| The phone | `nanomuse/phone/link.py`, `screen.py`, `operator.py`, `trace.py`, `nanomuse/tools/phone.py` | connected devices and request/response over the app's WebSocket; the screen as a screenshot plus a caption; the operator loop (MemGUI `mobile_use` dialect, coordinates on a 999 grid) with its own model; JSONL traces and their HTML rendering; `phone_screen` / `phone_act` / `phone_task` and their Sentinel assessment ([gui.md](gui.md)) |
| LLM | `nanomuse/llm/base.py`, `openai_chat.py`, `openai_responses.py`, `prompt_tools.py`, `factory.py`, `mock.py`; `catalogue.py` + `providers.json`, `chatgpt.py`, `codex.py`, `chatgpt_proxy.py` | `BaseLLM`, streaming with `<think>` filter, retries, prompt-based tool calling, `MockLLM` for tests; the provider catalogue (who covers chat, vision, image, video); the ChatGPT sign-in (PKCE, the token store) and the Chat Completions ↔ Codex Responses translation behind `provider = "chatgpt"` and `nanomuse chatgpt proxy` |
| Memory, goals | `nanomuse/memory/store.py`, `nanomuse/memory/consolidate.py`, `nanomuse/goals/store.py` | SQLite; keyword and meaning-based retrieval read the whole store, not the listing's 1,000-row default, and the keyword postings are reused until the database changes (edits, forgets, restores, writes from another connection); rare-word (IDF) ranking for memory injection, words in any alphabetic script plus CJK bigrams; the tidy-up planner and its checks, which refuse a merge they cannot judge; a change log with undo |
| App server | `nanomuse/server/service.py`, `outbox.py`, `api.py`, `webui.py`, `events.py` | threads and workers, durable admission and recovery for scheduled work, REST + WebSocket, `UI` implementation that turns callbacks into events, timeline persistence |
| Front-end | `web/src/` | React + TypeScript + Tailwind; `store.tsx` (state, WebSocket), `screens/` (tabs), `components/` (cards, avatar, markdown) |
| Terminal | `nanomuse/console.py`, `nanomuse/cli.py` | Rich console UI with inline approvals; Typer commands |
| Config, schema | `nanomuse/config.py`, `nanomuse/schema.py` | Pydantic settings, message and tool-call models |

Memory tidy-up calls the model outside SQLite's write transaction. Each proposed change is
applied only if all source rows still match the ones the model saw. The check, mutation and
Undo entry share one write transaction. Semantic recall reads the current rows after awaiting
embeddings and only uses vectors whose text hash still matches. Forget removes active memory
and its cached vectors, not the Undo history or text already copied to a chat or a backup.

Before sending a Responses API request, the runtime (`openai_responses` and the Codex
Responses translation in `codex.py`), Android and iOS serializers make
`function_call.call_id` values unique within that request and apply the same request-local
rewrite to each paired `function_call_output`; reasoning item ids are left unchanged.

## The `UI` protocol

Anything that can show the agent to a person implements `nanomuse/ui.py::UI`: text deltas, assistant messages, tool calls and results, Sentinel notices, `ask_approval()` and `ask_user()`. `ConsoleUI` is the terminal; `WebUI` turns the same callbacks into timeline events and WebSocket messages and parks approvals in futures until the app answers. A Telegram or desktop front-end would be another implementation of the same protocol, or a client of the HTTP API.

## Threads in the app

`MuseService` keeps one `MuseAgent` per thread, each with its own conversation and worker task, all sharing the memory and goals stores, the vault and the audit log. The main thread is the long conversation; side chats are separate threads; background goal passes run as separate turns in the main chat. A `contextvar` tells `WebUI` which thread a callback belongs to.

Appending a goal note and assigning the index of a new step each use one SQLite write statement.
Concurrent connections to the same goal database do not overwrite a note or choose the same next
index in these operations. This is not a lease for the whole agent or a replay guarantee for tools.

Scheduled work is recorded in SQLite before queueing, with a unique key for its source occurrence.
The local worker must commit `pending` → `running` before it can call the agent. The terminal's
one-off goal pass reserves `running` in the same transaction that creates it. These paths share an
OS lock on `scheduled-deliveries.db.writer` and only the lock holder can claim, admit or settle
deliveries. The lock is not a PID file and must not be unlinked while in use.

Recovery requeues only unstarted work in the original local chat. A started attempt without a
confirmed result becomes `indeterminate`; older `pending` rows that could already have run are
treated the same way on migration. `done` records a normally terminated run, not proof of a
particular external effect. `cancelled` consumes a skipped occurrence without reporting a firing.
After a terminal state the runtime can resume source acknowledgement separately, by comparing the
same occurrence rather than advancing a cadence again. An interrupted goal is paused for review.
This is neither fencing across hosts or old binaries nor exactly-once execution in external tools.

Timeline writes are coalesced but versioned: shutdown flushes the newest snapshot, and an
older worker write cannot replace it afterwards. The model conversation history is written
to a temporary file beside its destination and atomically replaced, so a failed write keeps
the previous valid JSON.

## Extension points

| Want to add… | Do this |
|---|---|
| A tool | subclass `BaseTool` in `nanomuse/tools/`, set `risk`, override `assess()` if a call can be more dangerous than the default, register it in `app.py::_build_tools`, add a test with `MockLLM` |
| A connector | prefer an MCP server (`[[mcp.servers]]`); write a tool only if the protocol does not fit |
| A model provider | most endpoints are covered by `openai` / `openai_responses`; otherwise implement `BaseLLM` and register it in `llm/factory.py` |
| A front-end | implement `UI` or drive the HTTP/WebSocket API in `docs/app.md` |
| A Sentinel behaviour | `policy.py` for decisions, `gate.py` for what happens around execution |

## Tests

```bash
python -m pytest -q                 # unit tests with MockLLM, no network
NANOMUSE_LIVE=1 python -m pytest -q -m live    # smoke test against your configured model
ruff check nanomuse tests && ruff format --check nanomuse tests
cd web && npm run build             # type-checks and rebuilds the app
```

`tests/test_server.py` drives the app server end to end with a scripted `MockLLM`: sending messages, approval cards, questions, goals, memory, files, settings.

[GUI regression](gui-regression.md) describes the fixed simulated tasks, independent
state checks and reference/live runners; its usage recorder does not require task budgets.

[Goal evaluation tasks](goal-eval.md) describes ten recorded task trajectories and the opt-in model run.
