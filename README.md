# Distributed Auction System

[![CI](https://github.com/daniel-omari/Distributed-Auction-System/actions/workflows/ci.yml/badge.svg)](https://github.com/daniel-omari/Distributed-Auction-System/actions/workflows/ci.yml)

A client-server auction platform built in Java, implemented in two stages: first as a
single authoritative server, then re-architected into a fault-tolerant, replicated
system that keeps running when individual servers crash.

The project combines two distributed-systems technologies that are often taught
separately: **Java RMI** for object-oriented remote calls between server components,
and **gRPC / Protocol Buffers** for the language-neutral interface that clients talk to.
Built for the Distributed Systems module (SCC.331) at Lancaster University.

## What's in the repository

Three self-contained Maven projects. The first two are the coursework: the second
builds directly on the design of the first, which makes the jump from "make it work"
to "make it survive failure" easy to follow. The third is a REST gateway added later.

| Project | What it is | Key ideas |
|---------|------------|-----------|
| [`single-server-auction/`](single-server-auction/) | One authoritative auction server behind a gRPC front-end. | RMI remote objects, a gRPC/RMI adapter, thread-safe shared state. |
| [`replicated-auction/`](replicated-auction/) | The same auction, replicated across several servers for fault tolerance. | A Raft-style replicated log: total ordering, terms, majority elections, exactly-once retries, and state recovery. |
| [`rest-gateway/`](rest-gateway/) | A Spring Boot JSON/HTTP API in front of the cluster, added later as a personal extension. | REST design, request validation, problem-detail errors, a JPA audit log, OpenAPI docs, tests. |

## Architecture

In both versions the **front-end** is the only component clients ever see. It exposes a
gRPC API and hides everything behind it. Clients are therefore identical across the two
versions - only what sits behind the front-end changes. The optional **REST gateway**
sits in front of that same gRPC API and translates it into JSON/HTTP for clients that
don't speak gRPC:

```mermaid
flowchart LR
    Browser -- "JSON / HTTP" --> Gateway[REST Gateway<br/>Spring Boot]
    Gateway -- gRPC --> FrontEnd
    FrontEnd -- RMI --> Cluster[(Replicated cluster)]
```

### Single-server

```mermaid
flowchart LR
    Client -- gRPC --> FrontEnd
    FrontEnd -- Java RMI --> AuctionServer[(Auction Server<br/>in-memory state)]
```

A client request arrives over gRPC, the front-end translates it into an RMI call on the
single auction server, and the server mutates its in-memory state and replies. Simple and
correct, but the auction server is a single point of failure.

### Replicated

```mermaid
flowchart LR
    Client -- gRPC --> FrontEnd
    FrontEnd -- RMI --> Leader[Replica 1 - Leader]
    Leader -- append --> R2[Replica 2]
    Leader -- append --> R3[Replica 3]
```

The single server is replaced by a group of replicas, each holding the full auction state
plus a log of the operations that produced it. One replica is elected **leader**, and
every state-changing operation flows through it:

1. The leader gives the operation the next sequence number and appends it to its log.
2. It sends the operation to the other replicas, which accept it only if their logs match.
3. Once a **majority** has it, the leader commits it and tells the others to commit too.

A single order of operations keeps every replica's state identical. The protocol follows
**Raft**, with the elections run by the front-end. If the leader becomes unreachable, a
majority votes in the replica with the most complete log, so no acknowledged work is lost,
and the request is retried without being applied twice. A replica that joins or restarts
gets the leader's log before it can vote.

## Tech stack

- **Java 17**
- **Java RMI** - remote calls between the front-end and the auction servers/replicas
- **gRPC + Protocol Buffers** - the client-facing API (`proto/auction.proto`)
- **Maven** - build, dependency management, and protobuf/gRPC code generation
- **Spring Boot 4 + Spring Data JPA** - the REST gateway and its audit log
- **JUnit** - tests for all three projects, including crashes and restarts in the cluster
- **Bash / Make** - scripts to launch and tear down the multi-process system

## Repository layout

```
.
|-- single-server-auction/    # Stage 1: single RMI server behind a gRPC front-end
|   |-- proto/                # gRPC service + message definitions
|   |-- src/main/java/
|   |   |-- client/           # sample gRPC client / smoke test
|   |   |-- frontend/         # gRPC service that adapts to RMI
|   |   `-- server/           # the auction logic (RMI remote object)
|   |-- src/test/             # auction rules, and the front-end over gRPC and RMI
|   |-- server.sh             # build and launch everything
|   `-- Makefile              # `make clean` to stop processes and tidy up
|
|-- replicated-auction/       # Stage 2: fault-tolerant, replicated version
|   |-- proto/
|   |-- src/main/java/
|   |   |-- client/           # sample gRPC client / smoke test
|   |   |-- common/           # operation, result, and log-entry types shared by replicas
|   |   |-- frontend/         # gRPC front-end + RMI admin + leader election
|   |   `-- replica/          # the replica: state machine + replication protocol
|   |-- src/test/             # replication protocol and failover tests
|   `-- server.sh             # build and launch everything
|
`-- rest-gateway/             # Spring Boot REST API in front of the gRPC front-end
    `-- src/
        |-- main/java/gateway/
        |   |-- api/          # controller, DTOs, error mapping
        |   |-- service/      # gateway logic behind a backend interface
        |   |-- grpc/         # gRPC client adapter for the front-end
        |   `-- audit/        # JPA audit log
        `-- test/             # service unit tests + controller slice tests
```

## Running it

Each project has its own README with prerequisites and step-by-step instructions:

- [single-server-auction/README.md](single-server-auction/README.md)
- [replicated-auction/README.md](replicated-auction/README.md)
- [rest-gateway/README.md](rest-gateway/README.md)

The short version, from either auction project's directory:

```bash
./server.sh        # builds with Maven, then starts the registry, servers, and front-end
```

Then, in a separate terminal, run the sample client to exercise the API:

```bash
mvn exec:java@client
```

## Concepts demonstrated

This project was a chance to implement, end to end, the ideas behind systems that stay
available under failure: remote procedure calls across process boundaries, an adapter
between two different RPC technologies, a replicated log with a total order of operations,
majority quorums, leader election with terms, exactly-once retries, and state recovery for
restarting nodes.
