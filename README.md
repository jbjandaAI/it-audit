# Audit Time Machine

Audit Time Machine is a small Clojure and Datomic Local application that demonstrates one temporal audit question:

> Why was a finding closed, based on which evidence, and what did the record look like at that transaction?

It runs as one JVM process with a server-rendered frontend. Datomic stores facts and history; optional evidence files are stored locally by generated UUID with their SHA-256 recorded in Datomic.

## Requirements

- JDK 21 or another supported LTS JDK
- Clojure CLI
- A browser

`rlwrap` is useful for a REPL but is not required by the application. Datomic Local is free and does not require an account, license key, external server, or cloud credentials.

## Run it

Download the pinned dependencies once:

```bash
clojure -P -M:run
```

Start the server:

```bash
clojure -M:run
```

Open <http://127.0.0.1:8080/findings>. The server binds only to loopback by default.

Mutable application data is written below `data/` and is ignored by version control:

- `data/datomic/audit-time-machine/audit/` contains Datomic Local data.
- `data/evidence/` contains optional uploaded files under generated UUID names.

Configuration is in [`resources/config.edn`](resources/config.edn).

## Five-minute demonstration

1. Create finding `F-001` as a high-severity finding for a source repository.
2. Add `E-001`, covering the first repository and explaining that the former contractor account was removed.
3. Close the finding with `E-001`, a reviewer, reason, and declared scope.
4. Keep the resulting comparison URL. Its final number is the Datomic closure transaction basis.
5. Add `E-002`, covering a second repository where access remains.
6. Reopen the finding using `E-002`.
7. Return to the comparison URL. It shows the current `Reopened` state beside the historical `Closed` state.
8. Open **Full history** to see status assertions and retractions obtained from Datomic history.

Files are optional for the workflow. Accepted uploads are text, CSV, PDF, PNG, and JPEG files up to 5 MB.

## Test it

```bash
clojure -M:test
```

The tests cover:

- Pure closure and reopening rules
- Immutable Datomic transaction builders
- Close, reopen, current, as-of, and history behavior
- Durable Datomic Local release and reconnect
- Compare-and-swap rejection of stale transitions
- Duplicate request rejection
- Evidence filename, media-type, path-containment, size, and SHA-256 behavior
- The complete browser flow through the Ring handler

## REPL

Start a REPL with the application classpath:

```bash
rlwrap clojure -M
```

Then start or stop the server interactively:

```clojure
(require '[audit-time-machine.main :as main])
(main/start!)
(main/stop!)
```

## Current frontend

The frontend uses Ring, Reitit, Hiccup, HTML forms, and plain CSS. It has no ClojureScript, JavaScript framework, Node.js, or client-side state. Datomic remains the source of truth, and successful writes use Post/Redirect/Get.

## Prototype boundaries

This is a learning prototype, not a production audit platform. In particular:

- The typed actor and reviewer are not authenticated identities.
- Local evidence files are not WORM storage, malware-scanned, digitally signed, or legally retained.
- Datomic history is not an independent tamper-proof archive or blockchain.
- Evidence metadata does not prove that evidence is complete or truthful.
- The application is intended for one process and a small local dataset.
- There is no authorization, SSO, multi-tenancy, high availability, or production backup procedure.

Stop the application before manually copying `data/` for a learning-demo backup.
