# Single-Server Auction

Stage one of the [Distributed Auction System](../README.md): a single authoritative
auction server, fronted by a gRPC service that clients connect to.

## How it works

Clients never talk to the auction server directly. They call the **front-end** over gRPC;
the front-end looks the auction server up in the RMI registry and forwards each call to it.

```
client  --gRPC-->  FrontEndServer  --Java RMI-->  AuctionServer (in-memory state)
```

- **`server/`** - the auction itself, an RMI remote object (`AuctionImpl`) implementing the
  `Auction` interface. It holds all state (users, items, owners, highest bidders) in
  thread-safe maps, and every operation is synchronized so concurrent client calls stay
  consistent.
- **`frontend/`** - `FrontEndImpl` is a thin adapter: it implements the generated gRPC
  service and maps each gRPC call onto the equivalent RMI call, then maps the result back.
- **`client/`** - `AuctionClient` is a small smoke test that walks through the full
  lifecycle (register -> list -> bid -> close) plus a handful of edge cases.
- **`src/test/`** - tests for the auction rules and concurrent bids, and for the front-end
  over real gRPC and RMI.
- **`proto/auction.proto`** - the gRPC service and message definitions. Maven generates the
  Java stubs from this at build time.

## Prerequisites

- Java 17+
- Maven 3.8+
- A Linux/macOS shell
- Ports **1099** (RMI registry) and **50055** (gRPC front-end) free

## Build & run

From this directory:

```bash
./server.sh
```

The script:

1. builds the project with `mvn clean package`,
2. starts `rmiregistry` on port 1099,
3. starts the auction server (`server.ServerMain`),
4. starts the gRPC front-end (`frontend.FrontEndServer`).

Process IDs are written to `.pids/` so everything can be shut down cleanly later.

Once it's up, run the sample client in another terminal:

```bash
mvn exec:java@client
```

## Stopping

```bash
make clean
```

This reads the PIDs from `.pids/`, sends `TERM` (then `KILL` if needed), removes the PID
files, runs `mvn clean`, and does a best-effort `pkill` of any leftover processes.

## Troubleshooting

**"Address already in use" / `rmiregistry` won't start.** A previous registry is still
running. Run `make clean`, or `pkill rmiregistry`, and try again.
