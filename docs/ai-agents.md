# AI agents (Milestone 4)

Milestone 4 adds AI on top of the working booking system. It uses Spring AI 1.1 with
Google's Gemini API through an AI Studio API key. There are two agents, a small policy
knowledge base used for retrieval (RAG), and an MCP server. None of it adds business
rules. Every fact comes from, and every change goes through, the same service layer
the REST API uses.

```mermaid
flowchart TB
    subgraph app["Spring Boot application"]
        chat["POST /api/assistant/chat<br/>AgentController"]
        admin["POST /api/admin/return-notices"]
        cron["@Scheduled, hourly"]
        mcp["POST /mcp<br/>(HTTP Basic chain)"]

        ra["RentalAssistant (Agent 1)<br/>ChatClient + chat memory"]
        rr["ReturnReminderAgent (Agent 2)"]
        ct["CatalogTools (read-only)<br/>listEquipment, findAvailableSlots, searchPolicies"]
        bt["BookingTools (as the signed-in customer)<br/>myRentals, bookSlot, cancelRental<br/>confirm-before-write gate"]
        pk["PolicyKnowledge<br/>SimpleVectorStore"]

        svc["SlotService / BookingService<br/>(@Transactional, row lock)"]
        repo["Repositories (JDBC)"]
        gw["NotificationGateway"]

        chat --> ra
        ra --> ct & bt
        mcp --> ct
        ct --> svc & pk
        bt --> svc
        admin & cron --> rr
        rr --> repo & pk & gw
        svc --> repo
    end
    gemini[("Gemini API<br/>chat + embeddings")]
    ra & rr -->|prompts, tool calls| gemini
    pk -->|embeddings| gemini
    repo --> db[("PostgreSQL")]
```

## Configuration

| Variable | Default | Purpose |
| --- | --- | --- |
| `GEMINI_API_KEY` | `not-set` | A free API key from Google AI Studio. Only the key is configured, with no project or location, so Spring AI calls the Gemini Developer API and not Vertex AI. |
| `GEMINI_MODEL` | `gemini-3.5-flash-lite` | The chat model. Embeddings use `gemini-embedding-001`. |

The key lives only in the gitignored `.env`. Compose passes it to the app container.
For a local `mvn spring-boot:run`, either export it or add
`-Dspring-boot.run.arguments=--spring.config.import=optional:file:.env[.properties]`.

Without a key the app still starts, and so does CI: everything else works and AI calls
return 503. The free tier allows the default model about 15 requests per minute and
500 per day. One chat turn costs 2–4 requests, because each tool round trip is
another request.

## Agent 1: the chat assistant

`POST /api/assistant/chat` takes `{"message": "..."}` and returns `{"reply": "..."}`.
It is for customers only. `RentalAssistant` builds a `ChatClient` with these parts:

- **A system prompt.** It gives the current Pacific time and tells the model to use a
  tool for every fact, answer policy questions only from `searchPolicies`, book and
  cancel in two steps, and offer only the open slots that `bookSlot` lists when a slot is
  taken.
- **Tools** (Spring AI `@Tool` methods):

  | Tool | Does | Backed by |
  | --- | --- | --- |
  | `listEquipment` | Equipment and its `serviceId` | `SlotService.equipment` |
  | `findAvailableSlots(serviceId?)` | Up to 20 open slots, earliest first | `SlotService.findAvailable` |
  | `searchPolicies(question)` | The 3 most relevant policy sections | `PolicyKnowledge` (RAG) |
  | `myRentals` | The customer's rentals | `BookingService.customerAppointments` |
  | `bookSlot(slotId)` | Proposes, then books once confirmed; lists open slots if this one is taken | `SlotService.availableSlot`, `SlotService.alternativesTo`, `BookingService.book` |
  | `cancelRental(appointmentId)` | Proposes, then cancels once confirmed | `BookingService.cancel` |

- **Chat memory.** `MessageChatMemoryAdvisor` keeps the last 20 messages for each
  conversation. The conversation id is the HTTP session id, so follow-ups like "book
  the second one" work across turns.

Gemini decides which tools to call and in what order. A single turn can chain several
calls, for example listing equipment, then finding slots, then proposing a booking.
Times reach the model as Pacific-time strings such as `Wed Sep 8, 2027 8:00 AM`, so it
never has to convert UTC. `findAvailableSlots` has no date filter, and the model reads
the dates in its results. Given a one-day filter, it passed Sep 1 for "early September"
and wrongly found nothing, or checked day by day.

### Identity

The customer id comes from the session principal. The server places it in Spring AI's
`ToolContext`. It is not a tool parameter, so the model cannot name or change the user.
A booking therefore goes through `BookingService` as that customer, under the same
ownership checks as the REST API.

### Confirm before write

The gate is enforced in code, not only described in the prompt:

1. A write tool's first call does nothing. It records a proposal (`book 42`) for the
   conversation and returns `NOT DONE YET`, along with a summary for the model to show
   and ask about.
2. At the start of the next turn, `RentalAssistant` takes the stored proposal out and
   passes it in the `ToolContext` as the only action this turn may perform.
3. A write runs only if it matches that action exactly, and only once. Calling again in
   the same turn, choosing a different slot, or replying with anything else just
   produces a new proposal.

As a result, nothing is ever booked or cancelled in the turn that first mentions it.

### Taken slots and errors

- **Slot not open at proposal time.** If the slot is already booked, in the past, or
  unknown, `bookSlot` says so straight away.
- **Slot taken between proposal and confirmation.** The transactional
  `BookingService.book` (the Milestone 2 row lock) throws `ConflictException`, and the
  tool returns `Not done: Slot N is already booked.`
- **Either way**, the tool's reply lists up to 10 open slots to offer instead, from
  `SlotService.alternativesTo`. These are slots for the same equipment, or for any
  equipment when that one has none open. Two earlier versions left the lookup to the
  model:
  - Telling it to "offer other slots" made it list slots it had invented.
  - Telling it to call `findAvailableSlots` worked only some of the time. Smoke testing
    showed it often said "let me check" and stopped.
- **Unexpected errors** (`spring.ai.tools.throw-exception-on-error: true`). These fail
  the request instead of being sent to Google.
- **Gemini errors** (bad key, quota, outage). These map to 503 with the usual error
  JSON.

## Retrieval: the policy knowledge base

`src/main/resources/knowledge/rental-policies.md` holds the shop's rules: hours,
booking, cancellation, returns and late fees, deposit, payment, ID, safety, and
contact. `PolicyKnowledge` splits the file on its `## ` headings, embeds each section
with `gemini-embedding-001`, and keeps the vectors in Spring AI's in-memory
`SimpleVectorStore`. `search` returns the 3 nearest sections.

The store loads lazily, on the first search after each start. Startup and tests never
call the embedding API, and a failed load is retried on the next search.

Retrieval is a tool (`searchPolicies`) and not a `QuestionAnswerAdvisor`. Only policy
questions spend an embedding call, and the model can combine policy answers with the
other tools in the same turn.

## Agent 2: return-due notices

`ReturnReminderAgent` runs at the top of every hour (`agents.return-notices.cron`).
Admins can also run it on demand with `POST /api/admin/return-notices`, which is the
"Run now" button on the admin home page. Each run:

1. Finds BOOKED rentals that end within the next 24 hours and have not been reminded
   yet, up to 10 per run (`AppointmentRepository.findReturnsDue`).
2. Retrieves the late-return policy once from the knowledge base.
3. For each rental, asks Gemini for a short reminder. The prompt contains only the
   customer's first name, the equipment and asset tag, the provider, the Pacific-time
   return deadline, and the policy text. It never includes the email address.
4. Sends the reminder as a `RETURN_DUE` notification through `NotificationGateway`,
   with the idempotency key `appointment-{id}-RETURN_DUE`.
5. Sets `appointments.return_notice_sent_at` (Liquibase changeset `005`) only after
   the send succeeds.

A failed model call or send is logged as a warning and retried on the next run. The
idempotency key makes a repeat harmless. The 10-per-run cap keeps one run within the
free tier's per-minute limit. The endpoint returns the reminders it sent as
`[{"appointmentId", "message"}]`.

## MCP server (bonus)

The app is also an MCP server: Streamable HTTP in stateless mode at `POST /mcp`. It
exposes only the read-only `CatalogTools`, namely `listEquipment`,
`findAvailableSlots` and `searchPolicies`. Booking is not exposed, because it needs
the chat's confirm step and a signed-in customer.

`/mcp` has its own security filter chain:
- Any seed or real account works, authenticated with HTTP Basic on every request.
- No session cookie is created, so CSRF does not apply.
- A missing or wrong password gets 401 with `WWW-Authenticate: Basic`.

To connect Claude Code:

```bash
claude mcp add --transport http rental http://localhost:8080/mcp --header "Authorization: Basic $(printf 'customer@example.com:password' | base64)"
```

Or call it directly:

```bash
curl -u customer@example.com:password -H "Content-Type: application/json" -H "Accept: application/json, text/event-stream" --data '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' http://localhost:8080/mcp
```

## Observability

Spring AI's Micrometer observations appear on `/metrics` without any code:

- `gen_ai_client_operation_seconds`: Gemini latency, for chat and embedding
- `gen_ai_client_token_usage_total`: input and output tokens
- `spring_ai_tool_seconds`: time per tool call, by tool name
- `spring_ai_chat_client_seconds`: time per chat turn

## Tests

| Test | Checks |
| --- | --- |
| `AgentDoubleBookingTest` | Two customers confirm the same slot at once through the `bookSlot` tool, invoked the way Gemini invokes it (by name, with JSON). Exactly one booking succeeds and the other gets the conflict. Uses the real database and the real transaction. |
| `BookingToolsTest` | The confirm gate: propose first, book on the next turn only, no same-turn repeat, proposals expire, taken slots are not proposed and come back with open alternatives, cancelling only the customer's own rental |
| `CatalogToolsTest` | Tool JSON arguments, optional filters, Pacific-time formatting |
| `PolicyKnowledgeTest` | Splitting into sections, retrieval order, loading once, retrying after a failure (fake embeddings) |
| `ReturnReminderAgentTest` | The prompt contents (and no email), send-then-mark, failed sends left for retry, one failure not stopping the rest (fake `ChatModel`) |
| `AgentControllerTest` | Roles, validation, the 503 mapping, the admin trigger |
| `McpServerTest` | The 3 tools listed, Basic auth required, no session created |

None of the tests calls Gemini, so CI needs no key.

## Known limits

- Chat memory and pending proposals live in memory. They are lost on restart, they
  grow with the number of sessions, and they assume a single instance.
- The vector store is rebuilt, with 10 embedding calls, on the first policy question
  after each start.
- The free tier's latency varies from about 1 to 10 seconds per call, and its daily
  quota is small.
- The scheduler assumes one instance. Running several would need a claim `UPDATE` or
  ShedLock.
- MCP Basic auth sends the password with every request. That is fine on localhost; a
  real deployment needs HTTPS, and OAuth 2.1 is the upgrade path. Any signed-in MCP
  client can spend embedding quota through `searchPolicies`.
- `findAvailableSlots` returns at most the 20 earliest open slots, so a date further out
  is only visible for one piece of equipment at a time.
