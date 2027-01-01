# Replicated Auction

Stage two of the [Distributed Auction System](../README.md): the same auction, made
fault-tolerant by replicating it across several servers. Clients use the exact same gRPC
API as the [single-server version](../single-server-auction/); all of the replication
machinery lives behind the front-end.

## How it works

The single auction server is replaced by a group of **replicas**. Each replica holds the
full auction state plus a **log** of the operations that produced it. One replica is the
**leader**, which puts the operations in order; the front-end routes everything through it.

```mermaid
flowchart LR
    Client -- gRPC --> FrontEnd
    FrontEnd -- RMI --> S[Replica 1 - leader]
    S -- append --> R2[Replica 2]
    S -- append --> R3[Replica 3]
```

The replication protocol follows [Raft](https://raft.github.io/raft.pdf): terms, log
matching and majority elections. The main difference is that the front-end runs the
elections, where in Raft the replicas time out and start their own.

### Ordering and replication

Every state-changing operation (register, new auction, bid, close) follows the same path:

1. The front-end wraps the request in an `Operation` with a unique ID and sends it to the
   leader.
2. The leader checks that a **majority** of the replicas still follow it. If they don't,
   the operation is refused before it enters any log.
3. It gives the operation the next **sequence number**, adds it to its log and sends it to
   the others. They accept it only if the entry before it matches their own log. A replica
   that missed something says so, and the leader resends from that replica's last committed
   operation.
4. Once a majority has the operation it is **committed**: the leader applies it, replies,
   and tells the others to apply it too.

So every replica applies the same operations in the same order and ends up in the same
state. Read-only calls (`listItems`, `getSpec`) come straight from the leader's local state.

### Failure handling

- **Leader election.** If a call to the leader fails, the front-end starts a new **term**
  and asks every replica for its vote. It needs a majority, and picks the voter with the
  most complete log. Every committed operation is on a majority too, so the winner always
  has all of them. The front-end then repeats the call.
- **Old leaders are shut out.** A replica that has voted in a newer term refuses the old
  leader, so a leader that was only slow or cut off can't commit anything once it's replaced.
- **Retries are applied once.** Replicas remember the result of every operation by its ID.
  If the leader crashes after committing but before replying, the retry gets the original
  result back.
- **Recovery.** A replica that starts or restarts gets the whole log from the leader. Until
  it has one it can't vote, so an empty replica can't help elect a leader that's missing
  operations.
- **Clear errors.** Without a majority, clients get gRPC `UNAVAILABLE`.

### Tests

`mvn package` runs two JUnit suites, with real replicas calling each other over RMI:

- **`ReplicationTest`** drives the protocol one step at a time: replicas that miss
  operations, a leader that crashes halfway through a write, a replaced leader that tries
  to carry on, a restarted replica that tries to vote, and the same operation sent twice.
- **`FailoverTest`** is the client's view over gRPC: replacing all three replicas one after
  another without losing the auction, losing the majority, and crashing the leader while
  200 registrations come in from eight threads. Every client gets its own ID and none are
  skipped or repeated.

My first version of the protocol only had sequence numbers and a majority count, and
testing it turned up three bugs: a write refused for lack of a majority left a gap that
stalled the followers, a retry could be applied twice, and a follower that missed one
operation could stay behind. Terms, log matching and operation IDs fix all three.

### What it doesn't handle

- **The front-end is a single point of failure.** It holds the membership list and runs the
  elections, and only one can run at a time.
- **State lives in memory.** The auction survives as long as a majority of the replicas
  does. If two of the three are down at once, the cluster stops accepting work, and it
  needs a full restart if they come back empty.
- **The log is never trimmed**, so it grows with every operation.

## Source layout

- **`replica/`**: `ReplicaImpl` (the state machine plus the replication protocol) and
  `ReplicaMain` (startup and registration).
- **`frontend/`**: `FrontEndImpl` exposes the gRPC API, tracks replica membership, routes
  operations to the leader, and runs leader election. `FrontEndAdmin` is the RMI interface
  replicas use to join.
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
becomes the leader. Process IDs are tracked under `.pids/`; press `Ctrl+C` to shut
everything down.

Run the sample client in another terminal:

```bash
mvn exec:java@client
```

### Trying out fault tolerance

With the system running, kill the current leader's JVM (for example
`pkill -f 'exec.args=1'`, or use the PID in `.pids/replica1.pid`). The next client request
will trigger an election, a surviving replica is promoted, and the request succeeds against
the new leader.

## Troubleshooting

**"Address already in use" / `rmiregistry` won't start.** A previous registry or replica is
still running. Stop the system (`Ctrl+C`), then `pkill rmiregistry` and re-run `./server.sh`.
