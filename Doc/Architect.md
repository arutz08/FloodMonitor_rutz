# Architecture of the Flood Monitor

This file explains how the code is built and why. For the commands to run it, see [Commands.md](Commands.md).

## 1. The idea in one minute

A Spring Boot server simulates five river monitoring stations. Every few seconds it creates one new measurement per operational station. Clients can read this data in two ways:

- **REST** on port 8080, used by the browser page and `curl`
- **gRPC** on port 9090, used by the Python client

Both are only "front doors". Behind them is **one** simulation, **one** data store and **one** set of rules.

```text
 Python client                           Browser / curl
      │ gRPC (Protobuf, HTTP/2)                │ REST (JSON / XML)
      ▼                                        ▼
┌───────────────────────────┐      ┌───────────────────────────┐
│ grpc/                     │      │ controller/               │   Interface layer
│ FloodMonitorGrpcService   │      │ StationController         │   talks to the outside
│ + Mapper, Interceptor     │      │ + GlobalExceptionHandler  │
└─────────────┬─────────────┘      └─────────────┬─────────────┘
              └────────────────┬─────────────────┘
                               ▼
┌──────────────────────────────────────────────────────────────┐
│ service/                                                     │   Business layer
│ MonitoringService   validated queries                        │   knows nothing
│ SimulationService   creates measurements, warning levels     │   about gRPC
│ MeasurementFeed     stores and distributes new measurements  │
└──────────────────────────────┬───────────────────────────────┘
                               ▼
┌──────────────────────────────────────────────────────────────┐
│ repository/         stations and measurements in memory      │   Data layer
└──────────────────────────────────────────────────────────────┘
       model/  (Station, Measurement, enums) is used by all layers
```

**The most important rule:** dependencies only point downwards. The service layer does not know that gRPC exists, so the interface can change without touching the business logic.

## 2. Responsibilities and where they live

These are the eight responsibilities required in section 7 of the task. Java paths are relative to `src/main/java/com/example/floodmonitor/`.

| Responsibility | Location | What it does |
|---|---|---|
| Domain model | `model/` | `Station`, `Location`, `Measurement`, `WarningLevel`, `StationStatus` |
| Repository | `repository/` | Stores stations and the last 1000 measurements per station, safe for concurrent access |
| Service | `service/` | Simulation, warning calculation, filtering, validation, distribution |
| gRPC contract | `src/main/proto/flood_monitor.proto` | Messages and the six RPCs |
| Mapper | `grpc/FloodMonitorMapper` | Converts between domain and Protobuf objects |
| gRPC implementation | `grpc/FloodMonitorGrpcService`, `grpc/MeasurementStream` | Handles requests and live streams |
| Error handling | `grpc/GrpcExceptionInterceptor` | Turns exceptions into gRPC status codes |
| Client | `client/flood_client.py`, `client/stubs.py` | Calls the service and prints the results |

Supporting classes: `grpc/GrpcServerLifecycle` starts and stops the gRPC server with Spring. `service/ClockConfig` provides the clock, which tests replace with a controllable one.

### Generated and handwritten code

The `.proto` file is the single source for both languages:

```text
                         ┌─ Gradle build ──────> Java messages and stubs   (build/generated)
flood_monitor.proto ─────┤
                         └─ first client start ─> Python messages and stubs (client/generated)
```

Generated code is never edited and does not need to be committed.

## 3. The service layer

| Class | Question it answers |
|---|---|
| `SimulationService` | "What does the river do next, and how dangerous is it?" |
| `MeasurementFeed` | "Who wants to hear about this new measurement?" |
| `MonitoringService` | "Is this request valid, and what is the answer?" |

**There is only one simulator.** A subscription never starts a new one. It only registers a listener in `MeasurementFeed`, so all clients see the same measurements.

**Warning levels are calculated only on the server**, checked from top to bottom:

| Condition | Level |
|---|---|
| Station not active, no measurement, or measurement outdated | `UNKNOWN` |
| Water level ≥ critical threshold | `CRITICAL` |
| Water level ≥ warning threshold | `WARNING` |
| Rain ≥ 15 mm/h and water level ≥ 80 % of the warning threshold | `WARNING` |
| Otherwise | `NORMAL` |

A measurement is **outdated** when it is older than 3 × `simulation.interval`, which is 30 seconds by default.

## 4. Why there are two kinds of `Measurement`

There is a domain class `model.Measurement` and a generated Protobuf class `grpc.v1.Measurement`. They are separate on purpose: the contract with the clients stays stable even if the internal class changes.

`FloodMonitorMapper` is the only place that converts between them:

| Topic | Domain | Protobuf |
|---|---|---|
| Water level | meters | centimeters, rounded to 0.1 cm |
| Time | `Instant` | `google.protobuf.Timestamp` |
| Station status | `ACTIVE` | `STATION_STATUS_ONLINE` |
| | `MAINTENANCE` | `STATION_STATUS_MAINTENANCE` |
| | `DISABLED`, `FAILED` | `STATION_STATUS_OFFLINE` |
| Warning level | `NORMAL` | `WARNING_LEVEL_NORMAL` (same pattern for the others) |

`UNKNOWN` means "there is no current measurement". `UNSPECIFIED` means "no value was supplied" and is rejected as a filter.

## 5. What happens in a unary call

Example: `python client/flood_client.py station 1`

```text
1. Client       sends GetStation(station_id = "1") with a 5 s deadline
2. Interceptor  GrpcExceptionInterceptor wraps the call
3. gRPC service FloodMonitorGrpcService reads the ID and delegates
4. Service      MonitoringService validates the ID and loads the station
5. Mapper       FloodMonitorMapper converts it to a Protobuf message
6. Client       receives the message and status OK
```

If step 4 fails, the service throws a normal Java exception. The interceptor translates it, so no RPC method needs its own error handling:

| Cause | gRPC status |
|---|---|
| `InvalidInputException` | `INVALID_ARGUMENT` |
| `ResourceNotFoundException` | `NOT_FOUND` |
| Any other exception | `INTERNAL` with a general text, details only in the server log |
| Deadline expired | `DEADLINE_EXCEEDED`, created by gRPC |
| Client cancelled | `CANCELLED`, created by gRPC |
| Server shutting down or unreachable | `UNAVAILABLE` |
| Subscriber too slow | `RESOURCE_EXHAUSTED` |

## 6. What happens in a live subscription

Example: `python client/flood_client.py subscribe 1`

```text
SimulationService ──> MeasurementFeed ──┬──> MeasurementStream A (queue) ──> Client A
   one simulator       store + notify   └──> MeasurementStream B (queue) ──> Client B
```

1. The server validates the request **before** anything is registered.
2. It creates a `MeasurementStream` for this call and registers it in `MeasurementFeed`.
3. Each new measurement is stored and then offered to all subscribers whose station and warning level match.
4. The stream stays open until one of the ends below happens.

Storing and registering use the same lock. A subscriber therefore gets exactly the matching measurements created **after** its registration: none are lost and no old ones are replayed.

| End of the subscription | Status seen by the client |
|---|---|
| Client cancels (Ctrl+C or `--count` reached) | `CANCELLED` |
| Deadline expires (`--duration`) | `DEADLINE_EXCEEDED` |
| Client reads too slowly | `RESOURCE_EXHAUSTED` |
| Server shuts down | `UNAVAILABLE` |

In every case `MeasurementStream.release()` runs its cleanup exactly once: it marks the stream as terminated, empties the queue and removes the registration. After that, nothing more is sent. If a client disappears without closing the connection, HTTP/2 keepalive (every 30 s) detects it.

## 7. Slow-client strategy

**Problem:** the simulator keeps producing, but a client may read slowly or not at all. Without a limit, unsent measurements would pile up until the server runs out of memory.

**Solution:** every subscription has its own **bounded queue** with 32 places. If a new measurement arrives while the queue is full, the server ends this subscription with `RESOURCE_EXHAUSTED`.

```text
new measurement
      │
      ▼
 queue already full? ── yes ──> end with RESOURCE_EXHAUSTED, clear queue, remove subscription
      │ no
      ▼
 add to queue
      │
      ▼
 client ready (isReady)? ── yes ──> send queued measurements in order
      │ no
      ▼
 keep in queue, gRPC calls onReady when the client can receive again
```

| Question | Answer |
|---|---|
| Does the simulator wait for a slow client? | No, `offer()` only adds to the queue and returns. |
| Are other clients affected? | No, each subscription has its own queue. |
| Why end the stream instead of dropping values? | Silent gaps are dangerous in a warning system. The client sees a clear error, can subscribe again and load the gap with `ListMeasurements`. |
| When does the queue start to fill? | Only when gRPC reports "not ready". gRPC and HTTP/2 have small, limited buffers of their own that fill first. |
| Can the size be changed? | Yes, with `grpc.subscription.queue-capacity` in `application.properties`. |

`StreamObserver` is not thread-safe, but the simulator thread and gRPC threads both use it. All access therefore goes through `synchronized` methods of `MeasurementStream`.

The test `subscribe_endsSlowClientWithoutAffectingOthers` proves this behaviour: a full queue is still allowed, one more measurement ends the slow client, and a fast client on the same station continues.

## 8. Inactive or offline stations

If a station becomes inactive or offline, its subscriptions **stay open**. The simulator creates no measurements for it, so the client simply receives nothing. When the station is active again, the same subscription continues without a reconnect.

This is not an error: the subscription is still valid, there is just no news. To stop waiting, the client can cancel or set a deadline with `--duration`.

| Station status | New measurements? | Subscription |
|---|---|---|
| `ACTIVE` | Yes | Receives measurements |
| `MAINTENANCE` | Yes, battery is charging, level is `UNKNOWN` | Receives measurements |
| `DISABLED`, `FAILED` | No | Open, but silent |

The test `subscribe_staysOpenWhileStationIsDisabled` covers this.

## 9. The Python client

`FloodClient` keeps one channel per stub type and reuses it:

| Stub | Used for | Time limit |
|---|---|---|
| Blocking | All five unary calls | Deadline of 5 s, change with `--timeout` |
| Asynchronous (`grpc.aio`) | `subscribe` | Ctrl+C, `--count` or `--duration` |

Both channels are closed when the program exits. gRPC errors are shown as a readable message with the status code, not as a stack trace.

## 10. Changing the contract safely

Protobuf identifies fields by **number**, not by name. New fields get a new number and old numbers are never reused.

`water_temperature = 10` is the example in this project: it was added to `Measurement` later as an `optional` field. `FloodMonitorMapperTest` checks both directions against a copy of the old message: old clients ignore the new field, and new clients can tell that it is missing.

## 11. How the architecture is tested

| Test class | Level |
|---|---|
| `SimulationServiceTest` | Warning rules without Spring |
| `FloodMonitorMapperTest` | Mapping and contract compatibility |
| `FloodMonitorGrpcIntegrationTest` | All RPCs through generated stubs and an in-process server |
| `StationControllerTest` | REST interface |

The tests use fixed data, the periodic simulator is switched off, and the gRPC tests also control the clock. Results therefore do not depend on chance.
