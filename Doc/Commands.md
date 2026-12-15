# Commands for tests and showcase

Run all commands in the project folder. On Windows use `gradlew.bat` instead of `./gradlew`.

## 1. Run the tests

```bash
# Run all tests, even if nothing has changed
./gradlew cleanTest test

# Full clean build including code generation and tests
./gradlew clean build

# Only the gRPC integration tests
./gradlew cleanTest test --tests '*FloodMonitorGrpcIntegrationTest'

# Only one test, here the slow-client strategy
./gradlew cleanTest test --tests '*subscribe_endsSlowClientWithoutAffectingOthers'
```

Report: `build/reports/tests/test/index.html`

In IntelliJ, reload the Gradle project once (Gradle tool window, *Reload All Gradle Projects*). Then right-click `src/test/java` and choose *Run Tests*.

## 2. Set up the Python client (once)

```bash
python3 -m venv .venv
.venv/bin/pip install -r client/requirements.txt
```

## 3. Start the server (terminal 1)

A short interval of 2 seconds makes the showcase faster:

```bash
./gradlew bootRun --args='--simulation.interval=2000'
```

Ctrl+C stops the server. gRPC runs on port 9090, REST on port 8080.

## 4. Showcase (terminal 2)

Activate the environment first. The Python stubs are generated automatically on the first start.

```bash
# bash or zsh
source .venv/bin/activate

# fish
source .venv/bin/activate.fish
```

### Unary calls

```bash
# ListStations: all stations
python client/flood_client.py stations

# ListStations with filters
python client/flood_client.py stations --river Donau --active

# GetStation
python client/flood_client.py station 1

# GetLatestMeasurement
python client/flood_client.py latest 1

# ListMeasurements: the newest 5
python client/flood_client.py history 1 --limit 5

# ListMeasurements: period and warning level
python client/flood_client.py history 1 --from 2026-01-01T00:00:00Z --to 2030-01-01T00:00:00Z --level NORMAL
```

### Server streaming

```bash
# Live measurements, cancel with Ctrl+C, the server keeps running
python client/flood_client.py subscribe 1

# Stop after 3 measurements
python client/flood_client.py subscribe 1 --count 3

# Stop through a deadline after 10 seconds
python client/flood_client.py subscribe 1 --duration 10
```

To show that all clients share one simulation, run `subscribe 1` in two terminals. Both print the same values.

### Trigger an alert

The thresholds are lowered through REST (in meters). The alert is then read through gRPC.

```bash
# Lower the thresholds of station 2
curl -X PATCH 'http://localhost:8080/api/v1/stations/2/thresholds?warning=0.1&critical=0.2'

# ListAlerts
python client/flood_client.py alerts
python client/flood_client.py alerts --river Donau --level CRITICAL

# Restore the defaults
curl -X PATCH 'http://localhost:8080/api/v1/stations/2/thresholds?warning=3.0&critical=4.5'
```

### Offline station keeps its subscription

Terminal 2:

```bash
python client/flood_client.py subscribe 3
```

Terminal 3:

```bash
# No new measurements arrive, the subscription stays open
curl -X PATCH 'http://localhost:8080/api/v1/stations/3/status?status=DISABLED'

# Station 3 is listed as inactive
python client/flood_client.py stations --no-active

# Measurements continue in the same subscription
curl -X PATCH 'http://localhost:8080/api/v1/stations/3/status?status=ACTIVE'
```

### Error handling

```bash
# NOT_FOUND
python client/flood_client.py station 999

# INVALID_ARGUMENT: missing station ID
python client/flood_client.py latest ''

# INVALID_ARGUMENT: limit outside 1 to 1000
python client/flood_client.py history 1 --limit 5000

# INVALID_ARGUMENT: from is after to
python client/flood_client.py history 1 --from 2026-05-02T00:00:00Z --to 2026-05-01T00:00:00Z

# INVALID_ARGUMENT: NORMAL is not an alert
python client/flood_client.py alerts --level NORMAL

# DEADLINE_EXCEEDED: the time limit is far too short
python client/flood_client.py --timeout 0.000001 stations

# UNAVAILABLE: no server on this port
python client/flood_client.py --server localhost:9999 stations
```

To show `UNAVAILABLE` during a stream, run `subscribe 1` and stop the server with Ctrl+C in terminal 1.

### Interactive mode

Runs several commands over the same channel:

```bash
python client/flood_client.py shell
```

Then enter for example `stations`, `latest 1`, `subscribe 1 --count 2` and `exit`.

## 5. Inspect the service

### Without grpcurl

The Python client covers every RPC, so grpcurl is not needed for the showcase. This prints all RPCs of the contract with their request and response types:

```bash
PYTHONPATH=client python -c "
from stubs import pb
for m in pb.DESCRIPTOR.services_by_name['FloodMonitorService'].methods:
    print(m.name, '(', m.input_type.name, ') ->', 'stream' if m.server_streaming else '', m.output_type.name)
"
```

### With grpcurl (optional)

grpcurl is a separate program and must be installed first:

```bash
# Arch Linux / CachyOS (AUR)
yay -S grpcurl

# macOS
brew install grpcurl
```

For other systems, see the [releases](https://github.com/fullstorydev/grpcurl/releases). The server supports reflection, so the `.proto` file is not required.

```bash
# List the services
grpcurl -plaintext localhost:9090 list

# Show the contract
grpcurl -plaintext localhost:9090 describe floodmonitor.v1.FloodMonitorService

# Unary call: only inactive stations
grpcurl -plaintext -d '{"is_active": false}' localhost:9090 floodmonitor.v1.FloodMonitorService/ListStations

# Server streaming for 10 seconds
grpcurl -plaintext -max-time 10 -d '{"station_id": "1"}' localhost:9090 floodmonitor.v1.FloodMonitorService/SubscribeMeasurements
```

## 6. Different address or port

```bash
# Server
./gradlew bootRun --args='--grpc.server.port=9191'

# Client
python client/flood_client.py --server localhost:9191 stations
```
