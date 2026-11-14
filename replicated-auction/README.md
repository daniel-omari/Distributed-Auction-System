# Replicated Auction

Stage two of the [Distributed Auction System](../README.md): the same auction, made
fault-tolerant by replicating it across several servers. Clients use the exact same gRPC
API as the [single-server version](../single-server-auction/); all of the replication
machinery lives behind the front-end.

## How it works

The single auction server is replaced by a group of **replicas**. Each replica holds the
full auction state plus a **log** of the operations that produced it. One replica is the
**sequencer** (leader); the front-end routes everything through it.

```mermaid
flowchart LR
    Client -- gRPC --> FrontEnd
    FrontEnd -- RMI --> S[Replica 1 - sequencer]
    S -- propose / commit --> R2[Replica 2]
    S -- propose / commit --> R3[Replica 3]
```

### Ordering and replication

Every state-changing operation (register, new auction, bid, close) follows the same path:

1. The front-end packages the request as an `Operation` and calls the sequencer.
2. The sequencer assigns it the next **sequence number**, appends it to its log, and
   **proposes** it to the other replicas.
3. When a **majority** of replicas acknowledge, the sequencer commits the operation locally
   and tells the others to **commit up to** that sequence number.

Because a single sequencer assigns the order and a majority must accept each operation
before it commits, every replica applies the same operations in the same order and ends up
in the same state. Read-only calls (`listItems`, `getSpec`) are served straight from the
sequencer's local state.

### Failure handling

- **Leader election.** If a call to the sequencer fails, the front-end probes the surviving
  replicas, demotes them all, and promotes the one reporting the **highest committed
  sequence number**, so the most up-to-date replica becomes the new leader and no
  acknowledged operation is lost. The failed request is then retried on the new leader.
- **Recovery / catch-up.** A replica that starts up (or restarts) asks the current leader
  for its committed log via `getEntriesAfter` and replays it before joining the membership,
  so it never serves stale data. The same mechanism lets a lagging replica fill gaps during
  `commitUpTo`.

### Tests

`mvn package` runs a small JUnit suite (`src/test/java/replica/ReplicationTest.java`) that
starts real replicas in one JVM against a local RMI registry and takes them "down" by
unbinding their names. It covers the normal path, a write with one replica down, a
follower refusing client operations, and two failure cases around a lost quorum.

Those last two exist because of a bug the tests were written to pin down. When a write was
refused for lack of a majority, the sequencer used to keep the sequence number it had
handed out. The next successful write then committed one slot later, every follower
stopped at the gap, and a later election could promote a stale replica. The sequencer now
gives the number back, and a follower that saw the refused proposal overwrites it.

### What it doesn't handle

This is a coursework-sized protocol, not Raft or Paxos, and it's worth being clear about
where it stops:

- **Retries can repeat an operation.** If the sequencer commits a write and crashes before
  replying, the front-end retries on the new leader and the write is applied again.
  Requests carry no ID to de-duplicate on.
- **No terms or epochs.** The front-end is the only thing that appoints leaders, so it is
  itself a single point of failure, and two front-ends would not be safe.
- **Fixed membership, in-memory state.** Replicas are whoever registered at start-up, and
  a full cluster restart loses everything.

## Source layout

- **`replica/`**: `ReplicaImpl` (the state machine plus the propose/commit/recover protocol)
  and `ReplicaMain` (startup, registry binding, and catch-up).
- **`frontend/`**: `FrontEndImpl` exposes the gRPC API, tracks replica membership, routes
  operations to the leader, and runs leader election. `FrontEndAdmin` is the RMI interface
  replicas use to find the leader and register themselves.
- **`common/`**: the `Operation`, `OperationResult`, and `LogEntry` types passed between
  the front-end and the replicas.
- **`client/`**: `AuctionClient`, the same end-to-end smoke test as the single-server
  version.
- **`proto/auction.proto`**: the gRPC service and message definitions.
- **`src/test/`**: the replication tests described above.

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

The script builds the project, starts `rmiregistry`, starts the front-end, and then starts
**three replicas** (`replica1`, `replica2`, `replica3`). The first replica to register
becomes the sequencer. Process IDs are tracked under `.pids/`; press `Ctrl+C` to shut
everything down.

Run the sample client in another terminal:

```bash
mvn exec:java@client
```

### Trying out fault tolerance

With the system running, kill the current sequencer's JVM (for example
`pkill -f 'exec.args=1'`, or use the PID in `.pids/replica1.pid`). The next client request
will trigger an election, a surviving replica is promoted, and the request succeeds against
the new leader.

## Troubleshooting

**"Address already in use" / `rmiregistry` won't start.** A previous registry or replica is
still running. Stop the system (`Ctrl+C`), then `pkill rmiregistry` and re-run `./server.sh`.
