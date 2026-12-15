DEZSYS_GK72_FLOODMONITOR_GRPC

Link to Github repository: https://github.com/ThomasMicheler/DEZSYS_GK_HELLOWORLD_GRPC.git

This lesson introduces the Remote Procedure Technology (RPC).
Introduction

This exercise is intended to demonstrate the functionality and implementation of Remote Procedure Call (RPC) technology using the Open Source High Performance gRPC Framework gRPC Frameworks (https://grpc.io). It shows that this framework can be used to develop a middleware system for connecting several services developed with different programming languages.

Document all individual implementation steps and any problems that arise in a log (Markdown). Create a GITHUB repository for this project and add the link to it in the comments.
Description

Starting point:** Your implementation of the previous exercise, DEZSYS_GK71_FLOODMONITOR_REST.

Several monitoring stations are located along a river as part of a flood early-warning system. The stations regularly record water levels, discharge, precipitation, and environmental data.

In the previous exercise, these measurements were made available through a REST interface using JSON and XML. The system must now be extended with a gRPC interface.

A Python client retrieves stations, historical measurements, and current warnings through generated client stubs. In addition, clients can subscribe to a continuous stream of new measurements instead of repeatedly requesting updates.

The existing simulation, repositories, and warning-level calculation should be reused. The objective is not to implement the business logic again, but to extend it through a different communication framework.

Scope: Unary RPCs and server-side streaming are mandatory. Client-side and bidirectional streaming are optional extensions. A browser client is not required.
Prerequisites

    Python programming skills
    Maven or Gradle
    Git
    Completion of the previous Flood Monitor exercise, or an equivalent implementation
    Basic knowledge of asynchronous programming and concurrency

Learning objectives

After completing this exercise, you can:

    explain the fundamental concepts of gRPC and Protocol Buffers,
    define a versioned service contract in a .proto file,
    generate Java message classes, Pyhton scripts, server interfaces, and client stubs,
    implement unary and server-streaming RPCs,
    map domain objects to Protocol Buffer messages,
    validate requests and return appropriate gRPC status codes,
    handle deadlines, cancellation, and stream termination,
    consume a gRPC service from a Python client,
    test gRPC communication automatically,
    explain differences between REST and gRPC.

Scenario and data model

Continue using the stations and measurements from the previous exercise.

A measurement contains at least:
Property 	Description 	Unit / representation
stationId 	Identifier of the monitoring station 	Text
timestamp 	Time of measurement 	google.protobuf.Timestamp
waterLevel 	Current water level 	cm
flowRate 	Discharge 	m³/s
rainfall 	Precipitation rate for the preceding hour 	mm/h
temperature 	Air temperature 	°C
batteryLevel 	Station battery level 	%
status 	Technical station status 	Enum
warningLevel 	Calculated flood warning level 	Enum

A station contains at least id, name, river, location, normalWaterLevel, warningWaterLevel, criticalWaterLevel, and isActive.

The location consists of latitude and longitude.

Retain the existing domain classes:

    Station
    Location
    Measurement
    WarningLevel
    StationStatus

Keep domain classes separate from generated Protocol Buffer classes. For the wire format, use prefixed enum values and an explicit zero value, for example:

enum WarningLevel {
WARNING_LEVEL_UNSPECIFIED = 0;
WARNING_LEVEL_NORMAL = 1;
WARNING_LEVEL_WARNING = 2;
WARNING_LEVEL_CRITICAL = 3;
WARNING_LEVEL_UNKNOWN = 4;
}

enum StationStatus {
STATION_STATUS_UNSPECIFIED = 0;
STATION_STATUS_ONLINE = 1;
STATION_STATUS_MAINTENANCE = 2;
STATION_STATUS_OFFLINE = 3;
}

WARNING_LEVEL_UNKNOWN is a domain state: no sufficiently recent, valid measurement is available. WARNING_LEVEL_UNSPECIFIED means that no concrete enum value was supplied.
Assignment
1. Set up the project

Extend the existing project or create a related multi-module project.

Recommended logical modules:

    Contract: .proto definitions and generated classes
    Server: repositories, business logic, simulation, and gRPC services
    Client: Python application

A single build with clearly separated packages is also acceptable.

Use:

    Java/Python
    Maven or Gradle
    gRPC Java
    Protocol Buffers
    A compatible HTTP/2 transport, such as grpc-netty-shaded
    A suitable automated testing framework

Spring Boot may continue to manage the application lifecycle and dependency injection. It is not a requirement of gRPC itself.

Store Protocol Buffer definitions under:

src/main/proto

Integrate code generation into the build:

mvn clean verify

or:

./gradlew clean build

A clean checkout must build without manually running protoc or copying generated source files.

Document how to start the server and client separately. Make the server address and port configurable; use port 9090 as the exercise default.

The previous REST interface may remain available, but it must not be used as an intermediary by the gRPC client.
2. Reuse and extend the measurement simulation

Reuse the simulator from the previous exercise.

It must:

    provide at least three monitoring stations,
    generate measurements regularly for active, operational stations,
    consider previous measurements when generating new values,
    maintain realistic relationships between precipitation, water level, and discharge,
    keep water levels non-negative,
    keep battery levels between 0 and 100,
    stop generating measurements for inactive or offline stations.

The simulation interval must remain configurable.

Extend the application so that a newly stored measurement can be delivered to active gRPC subscribers.

Important: Opening a subscription must not start another simulator. All clients observe the same underlying measurement generation.

Repositories and subscriber management must support concurrent access.
3. Calculate warning levels

Reuse the server-side warning calculation.
Condition 	Warning level
Water level below warning threshold 	NORMAL
Water level at or above warning threshold, but below critical threshold 	WARNING
Water level at or above critical threshold 	CRITICAL
No sufficiently recent, valid measurement 	UNKNOWN

Define and document when a measurement becomes outdated. Clients must not determine or override calculated warning levels.

If additional rules consider precipitation or the rate of water-level increase, document them and test their boundary conditions.
4. Define the gRPC service contract

Create a file named flood_monitor.proto.

Use:

    syntax = "proto3";
    the Protocol Buffer package floodmonitor.v1,
    an appropriate java_package,
    java_multiple_files = true,
    google.protobuf.Timestamp for timestamps.

Define the following service. The referenced request and response messages must be designed and implemented by you:

service FloodMonitorService {
rpc ListStations(ListStationsRequest)
returns (ListStationsResponse);

rpc GetStation(GetStationRequest)
returns (Station);

rpc GetLatestMeasurement(GetLatestMeasurementRequest)
returns (Measurement);

rpc ListMeasurements(ListMeasurementsRequest)
returns (ListMeasurementsResponse);

rpc ListAlerts(ListAlertsRequest)
returns (ListAlertsResponse);

rpc SubscribeMeasurements(SubscribeMeasurementsRequest)
returns (stream Measurement);
}

Required behavior:
RPC 	Description 	Communication type
ListStations 	Retrieve stations with optional filters 	Unary
GetStation 	Retrieve one station 	Unary
GetLatestMeasurement 	Retrieve the latest stored measurement 	Unary
ListMeasurements 	Retrieve historical measurements 	Unary
ListAlerts 	Retrieve current warnings 	Unary
SubscribeMeasurements 	Receive newly generated measurements 	Server streaming

Required filters:

    Stations: river, isActive, warningLevel
    Historical measurements: stationId, from, to, limit, warningLevel
    Alerts: river, warningLevel
    Subscription: stationId, optional warningLevel

Use presence-aware fields where omission differs from a default value. In particular, an omitted isActive filter must be distinguishable from isActive = false.

For this exercise, an alert is a station's latest measurement when its effective warning level is WARNING or CRITICAL and the measurement is not outdated.
5. Implement gRPC error handling and call lifecycle

Use gRPC status codes rather than HTTP status codes or success messages containing error text.
Situation 	gRPC status
Successful request 	OK
Missing required station ID, invalid period, invalid filter, or invalid limit 	INVALID_ARGUMENT
Station or requested measurement not found 	NOT_FOUND
Deadline expires 	DEADLINE_EXCEEDED
Client cancels a call 	CANCELLED
Service temporarily unavailable 	UNAVAILABLE
Unexpected server failure 	INTERNAL
Authentication missing or invalid, if implemented 	UNAUTHENTICATED
Authenticated caller lacks permission, if implemented 	PERMISSION_DENIED

Centralize exception-to-status mapping in a reusable component, such as a gRPC server interceptor or a shared error-handling utility.

Return useful descriptions without stack traces or internal implementation details.

For server-streaming calls:

    validate the request before sending measurements,
    deliver only measurements generated after the subscription has been registered,
    do not replay historical measurements,
    stop delivery when the client cancels or its deadline expires,
    remove subscriptions and release associated resources,
    never call onNext() after a terminal callback,
    terminate a response with either onCompleted() or onError(), not both,
    serialize access to each response observer,
    avoid unbounded buffering for slow clients.

Document your slow-client strategy. A bounded queue that terminates the subscription with RESOURCE_EXHAUSTED when full is an acceptable solution.

If a station becomes inactive or offline, the subscription may remain open without new measurements until generation resumes.
6. Implement a Python client

Create a command-line client that communicates directly with the gRPC server.

It must:

    list monitoring stations,
    display one station,
    display its latest measurement,
    retrieve historical measurements with filters,
    display current alerts,
    subscribe to live measurements,
    cancel a subscription without terminating the server,
    display understandable error messages.

Use:

    a generated blocking stub for unary requests,
    a generated asynchronous stub for the live subscription.

Display at least:

    station ID,
    timestamp,
    water level,
    discharge,
    precipitation,
    battery level,
    station status,
    warning level.

Unary requests must have a finite deadline. The subscription must have either a configurable deadline or an explicit cancellation mechanism.

Reuse channels rather than creating one for every request. Shut down channels cleanly when the application exits.

Optional browser extension: Retain the previous webclient through a REST adapter or investigate gRPC-Web. Explain why an ordinary browser client cannot simply use the gRPC client API.
7. Structure the architecture

Separate at least these responsibilities:

    Domain model: business data classes and enums
    Repository: station and measurement storage
    Service: simulation, warning calculation and filtering
    gRPC contract: Protocol Buffer messages and services
    Mapper: conversion between domain and transport objects
    gRPC implementation: request handling and streaming
    Error handling: exception-to-status mapping
    Client: service consumption and presentation

The gRPC implementation must delegate business operations to the service layer.

If REST and gRPC remain available in parallel, both must use the same business logic and data storage.
8. Implement automated tests

Implement at least the following tests:

    Retrieve all stations.
    Retrieve an existing station.
    Request an unknown station and receive NOT_FOUND.
    Retrieve the latest measurement.
    Filter measurements by time period.
    Reject a period where from is after to.
    Distinguish an omitted isActive filter from false.
    Calculate NORMAL, WARNING, and CRITICAL, including threshold boundaries.
    Apply the default limit and reject limits outside the allowed range.
    Return an empty list when no measurements match.
    Deliver multiple new measurements through a subscription.
    Exclude measurements from other stations or warning levels.
    Remove the subscription after client cancellation.
    Observe DEADLINE_EXCEEDED for a deliberately delayed request.
    Preserve timestamps and enums during object mapping.

Use a controllable simulator, fixed test data, and a controllable clock where necessary.

Use gRPC integration tests through generated stubs, preferably with an in-process server and channel. Tests that only invoke service implementation methods directly are not sufficient.
9. Questions

Answer the following questions with source references:

    What is gRPC, and how does its communication model differ from the REST interface in the previous exercise?
    What role does HTTP/2 play in gRPC?
    What are Protocol Buffers, and what is the purpose of a .proto file?
    Which parts of the Java code are generated, and which parts must developers implement?
    How do unary, server-streaming, client-streaming, and bidirectional-streaming RPCs differ?
    Why must Protocol Buffer field numbers remain stable?
    How do an omitted scalar field and a field containing its default value differ? How can field presence be represented?
    How do gRPC status codes differ from HTTP status codes?
    What are deadlines and cancellation, and why are they important for long-running streams?
    What are the responsibilities of a channel, a stub, and a server interceptor?
    Why is a native gRPC service not consumed from browser JavaScript in exactly the same way as a REST endpoint?
    What must change when a new RPC is added to this project?
    Is gRPC always faster or more suitable than REST? Explain which workload and measurement conditions matter. ```

Assessment

    Group size: 1 person
    Assessment format: Git repository, cheatsheet, and a short assessment discussion

Requirements "predominantly fulfilled" ("überwiegend erfüllt")

    Build-integrated generation of Protocol Buffer classes and gRPC stubs
    At least three monitoring stations and rule-based simulation
    Implementation of all unary RPCs from Section 4
    Functional live subscription for one station
    Python client demonstrating unary and streaming communication
    Basic validation with INVALID_ARGUMENT and NOT_FOUND
    Automated tests for station retrieval, warning calculation, and stream delivery
    Answers to Section 10 with source references
    Documentation of AI prompts used

Requirements "fully fulfilled" ("zur Gänze erfüllt")

All preceding requirements, plus:

    All required filters and presence semantics
    Robust cancellation, subscription cleanup, and slow-client handling
    Appropriate deadlines and consistent error handling
    Full mandatory test coverage from Section 9
    Clean separation of domain, transport, and mapping responsibilities
    Complete API documentation and inspection examples
    Demonstration of a backward-compatible contract change
    A reasoned comparison with the previous REST implementation

Optional extensions do not compensate for missing mandatory requirements.
Submission

Submit a Git repository containing:

    complete handwritten source code,
    .proto files,
    build configuration with automatic code generation,
    README.md,
    configuration examples without credentials,
    automated tests,
    architecture and data-model description,
    mapping and enum conventions,
    simulation and warning rules,
    server and client startup instructions,
    examples of unary and streaming calls,
    screenshots or console transcripts of client interactions,
    explanation of deadlines, cancellation, and resource cleanup,
    comparison with the previous REST implementation,
    cheatsheet with answers and source references,
    documented AI prompts,
    brief reflection on problems encountered.

Generated source files do not need to be committed if the build reproduces them.
Acceptance criteria

The exercise is fully implemented when:

    A clean checkout builds and runs its tests using Maven or Gradle.
    Protocol Buffer and gRPC code is generated automatically.
    At least three monitoring stations are available.
    All mandatory unary RPCs work.
    Historical data can be filtered and limited correctly.
    A Python client receives live measurements through server streaming.
    Invalid requests produce appropriate gRPC statuses.
    Automated tests cover both unary and streaming communication.
