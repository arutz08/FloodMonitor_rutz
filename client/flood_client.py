#!/usr/bin/env python3
"""Command-line client for the gRPC service of the flood early-warning system.

Examples:
  python client/flood_client.py stations --river Donau
  python client/flood_client.py subscribe 1 --duration 60
  python client/flood_client.py shell
"""
import argparse
import asyncio
import os
import shlex
import sys
from datetime import datetime, timezone

import grpc

from stubs import pb, pb_grpc

LEVELS = ["NORMAL", "WARNING", "CRITICAL", "UNKNOWN"]

ERROR_TEXT = {
    grpc.StatusCode.INVALID_ARGUMENT: "Ungültige Anfrage",
    grpc.StatusCode.NOT_FOUND: "Nicht gefunden",
    grpc.StatusCode.DEADLINE_EXCEEDED: "Zeitüberschreitung, der Server hat nicht rechtzeitig geantwortet",
    grpc.StatusCode.UNAVAILABLE: "Server nicht erreichbar",
    grpc.StatusCode.RESOURCE_EXHAUSTED: "Abonnement vom Server beendet",
    grpc.StatusCode.INTERNAL: "Interner Serverfehler",
}


class FloodClient:
    """Holds and reuses one channel for unary calls and one for streaming."""

    def __init__(self, target: str, timeout: float):
        self._target = target
        self._timeout = timeout
        self._channel = grpc.insecure_channel(target)
        self._stub = pb_grpc.FloodMonitorServiceStub(self._channel)
        # The asynchronous channel is bound to an event loop and is only created when needed
        self._runner = asyncio.Runner()
        self._aio_channel = None

    def __enter__(self):
        return self

    def __exit__(self, *_):
        if self._aio_channel is not None:
            self._runner.run(self._aio_channel.close())
        self._runner.close()
        self._channel.close()

    # ---------- Unary, blocking stub, always with a deadline ----------

    def stations(self, river=None, is_active=None, level=None):
        # In Python Protobuf, None means "field not set"
        request = pb.ListStationsRequest(river=river, is_active=is_active, warning_level=to_level(level))
        return self._stub.ListStations(request, timeout=self._timeout).stations

    def station(self, station_id):
        return self._stub.GetStation(pb.GetStationRequest(station_id=station_id), timeout=self._timeout)

    def latest(self, station_id):
        return self._stub.GetLatestMeasurement(
            pb.GetLatestMeasurementRequest(station_id=station_id), timeout=self._timeout)

    def history(self, station_id, start=None, end=None, limit=None, level=None):
        request = pb.ListMeasurementsRequest(station_id=station_id, limit=limit, warning_level=to_level(level))
        if start is not None:
            request.from_time.FromDatetime(start)
        if end is not None:
            request.to_time.FromDatetime(end)
        return self._stub.ListMeasurements(request, timeout=self._timeout).measurements

    def alerts(self, river=None, level=None):
        request = pb.ListAlertsRequest(river=river, warning_level=to_level(level))
        return self._stub.ListAlerts(request, timeout=self._timeout).alerts

    # ---------- Server streaming, asynchronous stub ----------

    def subscribe(self, station_id, on_measurement, level=None, duration=None, count=None):
        """Blocks until Ctrl+C (KeyboardInterrupt), the deadline or count measurements."""
        self._runner.run(self._subscribe(station_id, on_measurement, level, duration, count))

    async def _subscribe(self, station_id, on_measurement, level, duration, count):
        if self._aio_channel is None:
            self._aio_channel = grpc.aio.insecure_channel(self._target)
        stub = pb_grpc.FloodMonitorServiceStub(self._aio_channel)
        request = pb.SubscribeMeasurementsRequest(station_id=station_id, warning_level=to_level(level))
        call = stub.SubscribeMeasurements(request, timeout=duration)
        received = 0
        try:
            async for measurement in call:
                on_measurement(measurement)
                received += 1
                if count is not None and received >= count:
                    break
        finally:
            # Has no effect if the call has already ended
            call.cancel()


# ---------- Conversion and output ----------

def to_level(name):
    return None if name is None else pb.WarningLevel.Value(f"WARNING_LEVEL_{name}")


def level_name(value):
    return pb.WarningLevel.Name(value).removeprefix("WARNING_LEVEL_")


def status_name(value):
    return pb.StationStatus.Name(value).removeprefix("STATION_STATUS_")


def parse_time(text):
    try:
        value = datetime.fromisoformat(text)
    except ValueError:
        raise argparse.ArgumentTypeError(f"'{text}' ist kein ISO-8601-Zeitpunkt") from None
    if value.tzinfo is None:
        value = value.replace(tzinfo=timezone.utc)
    # FromDatetime expects UTC
    return value.astimezone(timezone.utc).replace(tzinfo=None)


def positive(convert):
    def parse(text):
        try:
            value = convert(text)
        except ValueError:
            value = 0
        if not value > 0:
            raise argparse.ArgumentTypeError(f"'{text}' ist keine positive Zahl")
        return value
    return parse


MEASUREMENT_HEADER = (f"{'Station':<8} {'Zeitpunkt (UTC)':<20} {'Pegel cm':>9} {'Abfl. m³/s':>11} "
                      f"{'Regen mm/h':>11} {'Luft °C':>8} {'Akku %':>7} {'Status':<12} Warnstufe")


def measurement_row(m):
    time = m.timestamp.ToDatetime().strftime("%Y-%m-%d %H:%M:%S")
    return (f"{m.station_id:<8} {time:<20} {m.water_level:>9.1f} {m.flow_rate:>11.1f} "
            f"{m.rainfall:>11.1f} {m.temperature:>8.1f} {m.battery_level:>7.1f} "
            f"{status_name(m.status):<12} {level_name(m.warning_level)}")


def print_measurements(measurements):
    if not measurements:
        print("Keine passenden Messungen.")
        return
    print(MEASUREMENT_HEADER)
    for m in measurements:
        print(measurement_row(m))


def print_stations(stations):
    if not stations:
        print("Keine passenden Stationen.")
        return
    print(f"{'ID':<6} {'Name':<20} {'Fluss':<15} {'Aktiv':<6} {'Status':<12} Warnstufe")
    for s in stations:
        print(f"{s.id:<6} {s.name:<20} {s.river:<15} {'ja' if s.is_active else 'nein':<6} "
              f"{status_name(s.status):<12} {level_name(s.warning_level)}")


def print_station(s):
    position = f"{s.location.latitude:.4f}, {s.location.longitude:.4f}" if s.HasField("location") else "unbekannt"
    print(f"Station {s.id}: {s.name}\n"
          f"  Fluss:     {s.river}\n"
          f"  Position:  {position}\n"
          f"  Pegel cm:  normal {s.normal_water_level:.0f}, Warnung {s.warning_water_level:.0f}, "
          f"kritisch {s.critical_water_level:.0f}\n"
          f"  Aktiv:     {'ja' if s.is_active else 'nein'} ({status_name(s.status)})\n"
          f"  Warnstufe: {level_name(s.warning_level)}")


# ---------- Commands ----------

def run_subscribe(client, args):
    print(f"Abonnement für Station {args.station_id} gestartet, Abbruch mit Strg+C.")
    print(MEASUREMENT_HEADER, flush=True)
    try:
        client.subscribe(args.station_id, lambda m: print(measurement_row(m), flush=True),
                         level=args.level, duration=args.duration, count=args.count)
        print("Abonnement beendet.")
    except KeyboardInterrupt:
        print("\nAbonnement abgebrochen, der Server läuft weiter.")
    except grpc.RpcError as e:
        # With --duration the deadline is the intended end
        if e.code() != grpc.StatusCode.DEADLINE_EXCEEDED:
            raise
        print(f"Deadline nach {args.duration:g} s erreicht, Abonnement beendet.")


def add_commands(parser):
    commands = parser.add_subparsers(dest="command", required=True, metavar="BEFEHL")

    def command(name, help_text, run):
        p = commands.add_parser(name, help=help_text)
        p.set_defaults(run=run)
        return p

    p = command("stations", "Stationen auflisten",
                lambda c, a: print_stations(c.stations(a.river, a.active, a.level)))
    p.add_argument("--river")
    p.add_argument("--active", action=argparse.BooleanOptionalAction,
                   help="nur aktive (--active) oder nur inaktive (--no-active) Stationen")
    p.add_argument("--level", choices=LEVELS)

    p = command("station", "eine Station anzeigen", lambda c, a: print_station(c.station(a.station_id)))
    p.add_argument("station_id")

    p = command("latest", "letzte Messung anzeigen",
                lambda c, a: print_measurements([c.latest(a.station_id)]))
    p.add_argument("station_id")

    p = command("history", "historische Messungen anzeigen",
                lambda c, a: print_measurements(c.history(a.station_id, a.start, a.end, a.limit, a.level)))
    p.add_argument("station_id")
    p.add_argument("--from", dest="start", type=parse_time, metavar="ZEIT", help="z. B. 2026-05-01T08:00:00Z")
    p.add_argument("--to", dest="end", type=parse_time, metavar="ZEIT")
    p.add_argument("--limit", type=int, help="1 bis 1000, Standard am Server: 100")
    p.add_argument("--level", choices=LEVELS)

    p = command("alerts", "aktuelle Warnungen anzeigen",
                lambda c, a: print_measurements(c.alerts(a.river, a.level)))
    p.add_argument("--river")
    p.add_argument("--level", choices=LEVELS)

    p = command("subscribe", "neue Messungen live empfangen", run_subscribe)
    p.add_argument("station_id")
    p.add_argument("--level", choices=LEVELS)
    p.add_argument("--duration", type=positive(float), metavar="SEK", help="Deadline des Abonnements")
    p.add_argument("--count", type=positive(int), metavar="N", help="nach N Messungen abbrechen")
    return commands


def execute(client, args):
    """Runs a command and returns the exit code."""
    try:
        args.run(client, args)
        return 0
    except grpc.RpcError as e:
        text = ERROR_TEXT.get(e.code(), "Fehler")
        # For UNAVAILABLE and DEADLINE_EXCEEDED, details() only contains technical internals
        internal = e.code() in (grpc.StatusCode.UNAVAILABLE, grpc.StatusCode.DEADLINE_EXCEEDED)
        detail = "" if internal else f": {e.details()}"
        print(f"{text}{detail} [{e.code().name}]", file=sys.stderr)
        return 1


def run_shell(client, _args):
    """Runs several commands one after another over the same channels."""
    parser = argparse.ArgumentParser(prog="", add_help=False)
    add_commands(parser)
    print("Befehle: stations, station, latest, history, alerts, subscribe, exit (Details: BEFEHL -h)")
    while True:
        try:
            words = shlex.split(input("flood> "))
        except EOFError:
            print()
            return
        except KeyboardInterrupt:
            print()
            continue
        except ValueError as e:
            print(f"Ungültige Eingabe: {e}", file=sys.stderr)
            continue
        if not words:
            continue
        if words[0] in ("exit", "quit"):
            return
        try:
            args = parser.parse_args(words)
        except SystemExit:
            # argparse has already printed the message
            continue
        execute(client, args)


def main():
    parser = argparse.ArgumentParser(description="gRPC-Client für das Hochwasser-Frühwarnsystem")
    parser.add_argument("--server", default=os.environ.get("FLOOD_SERVER", "localhost:9090"),
                        metavar="HOST:PORT", help="auch über FLOOD_SERVER, Standard: localhost:9090")
    parser.add_argument("--timeout", type=positive(float), default=5.0, metavar="SEK",
                        help="Deadline für Unary-Aufrufe, Standard: 5")
    add_commands(parser).add_parser(
        "shell", help="interaktiver Modus").set_defaults(run=run_shell)
    args = parser.parse_args()

    with FloodClient(args.server, args.timeout) as client:
        return execute(client, args)


if __name__ == "__main__":
    sys.exit(main())
