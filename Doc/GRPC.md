# gRPC-Schnittstelle des Flood Monitors

Erweiterung der REST-Übung um gRPC. Start und Installation stehen in der [README](../README.md).

## 1. Arbeitsschritte

| Nr. | Schritt | Ergebnis |
|---|---|---|
| 1 | Build | Protobuf-Plugin erzeugt Java-Klassen und Stubs bei jedem Build |
| 2 | Vertrag | `flood_monitor.proto` mit Package `floodmonitor.v1` |
| 3 | Service-Schicht | Gemeinsame Validierung für REST und gRPC, Verteilung neuer Messungen an Abonnenten |
| 4 | gRPC-Server | Endpunkte, Mapper, Fehlerbehandlung, Streaming, Start und Stopp |
| 5 | Tests | Integrationstests über generierte Stubs |
| 6 | Python-Client | Alle RPCs über die Kommandozeile |
| 7 | Dokumentation | Diese Datei, Cheatsheet und Mitschnitt |

## 2. Architektur

```text
Python-Client ──gRPC──> FloodMonitorGrpcService ─┐
                                                 ├─> MonitoringService ─> SimulationService ─> Repositories
Browser / curl ─REST──> StationController ───────┘           │                    │
                                                             └──> MeasurementFeed <┘
```

| Aufgabe | Ort |
|---|---|
| Domain-Modell | `model/` |
| Speicherung | `repository/` |
| Simulation, Warnstufe, Filter | `service/SimulationService` |
| Validierte Abfragen für REST und gRPC | `service/MonitoringService` |
| Speichern und Verteilen neuer Messungen | `service/MeasurementFeed` |
| Vertrag | `src/main/proto/flood_monitor.proto` |
| Umwandlung Domain und Protobuf | `grpc/FloodMonitorMapper` |
| RPC-Methoden | `grpc/FloodMonitorGrpcService` |
| Ein laufendes Abonnement | `grpc/MeasurementStream` |
| Fehler zu Statuscodes | `grpc/GrpcExceptionInterceptor` |
| Start und Stopp des Servers | `grpc/GrpcServerLifecycle` |
| Client | `client/flood_client.py`, Stubs in `client/stubs.py` |

Die Service-Schicht kennt kein gRPC. Die generierten Klassen liegen unter `build/generated` im Package `com.example.floodmonitor.grpc.v1` und werden nicht eingecheckt.

## 3. Datenmodell und Mapping

Das Domain-Modell der REST-Übung rechnet in Metern. Der Mapper rechnet für gRPC in Zentimeter um und rundet auf 0,1 cm.

| Domain (`Measurement`) | Protobuf (`Measurement`) | Einheit im Vertrag |
|---|---|---|
| `stationId` | `station_id` | |
| `timestamp` (`Instant`) | `timestamp` (`google.protobuf.Timestamp`) | UTC, Nanosekunden |
| `waterLevel` (m) | `water_level` | cm |
| `waterFlow` | `flow_rate` | m³/s |
| `precipitation` | `rainfall` | mm/h |
| `airTemperature` | `temperature` | °C |
| `batteryLevel` | `battery_level` | % |
| `status` | `status` | Enum |
| `warningLevel` | `warning_level` | Enum |
| `waterTemperature` | `water_temperature` (optional) | °C |

| Domain (`Station`) | Protobuf (`Station`) |
|---|---|
| `stationName` | `name` |
| `normalWaterLevel`, `warningThreshold`, `criticalThreshold` (m) | `normal_water_level`, `warning_water_level`, `critical_water_level` (cm) |
| `status == ACTIVE` | `is_active` |

**Enums:** Alle Werte tragen ihren Enum-Namen als Präfix, der Wert 0 ist immer `..._UNSPECIFIED`. Der Server sendet diesen nie und lehnt ihn als Filter ab.

| `StationStatus` Domain | Protobuf |
|---|---|
| `ACTIVE` | `STATION_STATUS_ONLINE` |
| `MAINTENANCE` | `STATION_STATUS_MAINTENANCE` |
| `DISABLED`, `FAILED` | `STATION_STATUS_OFFLINE` |

`WarningLevel` wird eins zu eins abgebildet. `UNKNOWN` ist ein fachlicher Zustand (keine aktuelle Messung), `UNSPECIFIED` heißt, dass kein Wert übermittelt wurde.

## 4. Simulation und Warnstufen

Die Simulationsregeln stehen in [Doc.md](Doc.md#simulationsregeln) und gelten weiter. Neu ist die Lufttemperatur: Sie ändert sich je Schritt leicht (σ = 0,2 °C) und bleibt zwischen -20 und 40 °C.

- Es gibt genau einen Simulator. Ein Abonnement startet keinen weiteren, alle Clients sehen dieselben Messungen.
- Deaktivierte und ausgefallene Stationen erzeugen keine Messungen.
- Stationen in Wartung senden weiter ihren Akkustand, mit Status `MAINTENANCE` und Warnstufe `UNKNOWN`. Sie gelten wie in der REST-Schnittstelle als nicht aktiv.

| Bedingung (von oben nach unten geprüft) | Warnstufe |
|---|---|
| Station nicht aktiv, keine Messung, oder Messung veraltet | `UNKNOWN` |
| Pegel ≥ kritischer Wert | `CRITICAL` |
| Pegel ≥ Warnwert | `WARNING` |
| Regen ≥ 15 mm/h und Pegel ≥ 80 % des Warnwerts | `WARNING` |
| sonst | `NORMAL` |

**Veraltet** ist eine Messung, die älter als 3 × `simulation.interval` ist, standardmäßig also 30 Sekunden.

Die Warnstufe an einer Messung wird beim Speichern festgelegt. `ListStations`, `GetStation` und `ListAlerts` berechnen die Stufe bei jedem Aufruf neu, sie berücksichtigen also geänderte Schwellwerte sofort.

## 5. API

Die Kommentare in der [.proto-Datei](../src/main/proto/flood_monitor.proto) sind die vollständige Referenz.

| RPC | Pflicht | Optionale Filter | Antwort |
|---|---|---|---|
| `ListStations` | | `river`, `is_active`, `warning_level` | Stationen |
| `GetStation` | `station_id` | | eine Station |
| `GetLatestMeasurement` | `station_id` | | letzte gespeicherte Messung |
| `ListMeasurements` | `station_id` | `from_time`, `to_time`, `limit`, `warning_level` | die neuesten Treffer, aufsteigend nach Zeit |
| `ListAlerts` | | `river`, `warning_level` | letzte Messung je gewarnter Station |
| `SubscribeMeasurements` | `station_id` | `warning_level` | Stream neuer Messungen |

- `from_time` und `to_time` entsprechen den Filtern `from` und `to`, beide Grenzen sind inklusive. Der Name vermeidet das Python-Schlüsselwort `from`.
- `limit` liegt zwischen 1 und 1000, Standard ist 100.
- `ListAlerts` erlaubt als `warning_level` nur `WARNING` und `CRITICAL`.
- Skalare Filter sind als `optional` deklariert. Der Server unterscheidet damit über `hasIsActive()` zwischen „nicht gesetzt“ (alle) und `false` (nur inaktive).

### Untersuchen mit grpcurl

Der Server bietet Reflection an, Werkzeuge brauchen die `.proto`-Datei daher nicht:

```bash
grpcurl -plaintext localhost:9090 list
grpcurl -plaintext localhost:9090 describe floodmonitor.v1.FloodMonitorService
grpcurl -plaintext -d '{"is_active": true}' localhost:9090 floodmonitor.v1.FloodMonitorService/ListStations
grpcurl -plaintext -d '{"station_id": "1", "limit": 5}' localhost:9090 floodmonitor.v1.FloodMonitorService/ListMeasurements
grpcurl -plaintext -max-time 30 -d '{"station_id": "1"}' localhost:9090 floodmonitor.v1.FloodMonitorService/SubscribeMeasurements
```

### Konfiguration

| Property | Standard | Bedeutung |
|---|---|---|
| `grpc.server.enabled` | `true` | gRPC-Server ein- oder ausschalten |
| `grpc.server.address` | `127.0.0.1` | Adresse, `0.0.0.0` für Zugriff von anderen Rechnern |
| `grpc.server.port` | `9090` | Port |
| `grpc.subscription.queue-capacity` | `32` | Puffer je Abonnent |
| `simulation.interval` | `10000` | Simulationsintervall in ms |

Die Verbindung ist unverschlüsselt und ohne Anmeldung. Deshalb ist der Server standardmäßig nur lokal erreichbar.

## 6. Fehlerbehandlung

Services werfen fachliche Exceptions. `GrpcExceptionInterceptor` übersetzt sie zentral:

| Ursache | gRPC-Status |
|---|---|
| `InvalidInputException` | `INVALID_ARGUMENT` |
| `ResourceNotFoundException` | `NOT_FOUND` |
| Client liest zu langsam | `RESOURCE_EXHAUSTED` |
| Server wird beendet oder ist nicht erreichbar | `UNAVAILABLE` |
| Deadline abgelaufen | `DEADLINE_EXCEEDED` (von gRPC) |
| Client bricht ab | `CANCELLED` (von gRPC) |
| alles andere | `INTERNAL` mit allgemeinem Text, Details nur im Server-Log |

## 7. Deadlines, Abbruch und Aufräumen

**Ablauf eines Abonnements:** Der Server prüft den Request, registriert den Abonnenten im `MeasurementFeed` und sendet ab dann jede passende neue Messung. Speichern und Verteilen sind gegenüber der Registrierung atomar, daher gehen keine Messungen verloren und historische werden nicht gesendet.

**Ende eines Abonnements:** Abbruch, abgelaufene Deadline und Verbindungsverlust lösen den `onCancelHandler` aus. `MeasurementStream` merkt sich das Ende, leert den Puffer und entfernt die Registrierung genau einmal. Danach wird weder `onNext()` noch ein zweiter Abschluss gesendet. Verschwindet ein Client ohne Verbindungsabbau, erkennt das der Server über HTTP/2-Keepalive (alle 30 s).

**Nebenläufigkeit:** Ein `StreamObserver` ist nicht threadsicher. Alle Zugriffe laufen deshalb über synchronisierte Methoden von `MeasurementStream`.

**Langsame Clients:** Der Server sendet nur, solange `isReady()` gilt, und puffert sonst bis zu 32 Messungen je Abonnent. Ist der Puffer voll, endet das Abonnement mit `RESOURCE_EXHAUSTED`. Der Simulator wartet nie, andere Abonnenten merken nichts davon.

**Client:** Unary-Aufrufe haben eine Deadline von 5 s (`--timeout`). Ein Abonnement endet mit Strg+C, nach `--count` Messungen oder mit der Deadline aus `--duration`. Je ein Channel für Unary und Streaming wird wiederverwendet und beim Beenden geschlossen.

## 8. Rückwärtskompatible Vertragsänderung

`water_temperature = 10` wurde nachträglich zu `Measurement` ergänzt: neue Feldnummer, `optional`, kein bestehendes Feld verändert.

`FloodMonitorMapperTest` belegt die Kompatibilität mit einer Kopie der alten Nachricht (`src/test/proto/measurement_before_change.proto`):

- **Alter Client, neuer Server:** Bekannte Felder werden richtig gelesen, das neue bleibt als unbekanntes Feld erhalten.
- **Neuer Client, alter Server:** `hasWaterTemperature()` ist `false`.

## 9. Tests

`./gradlew test` führt alle Tests aus, der Bericht liegt unter `build/reports/tests/test/index.html`. Die gRPC-Tests verwenden einen In-Process-Server, generierte Stubs, feste Daten und eine steuerbare Uhr.

| Geforderter Test | Methode in `FloodMonitorGrpcIntegrationTest` |
|---|---|
| Alle Stationen | `listStations_returnsAll` |
| Existierende Station | `getStation_existing` |
| Unbekannte Station | `getStation_unknown` |
| Letzte Messung | `getLatestMeasurement` |
| Filter nach Zeitraum | `listMeasurements_filtersByPeriod` |
| `from` nach `to` | `listMeasurements_rejectsFromAfterTo` |
| `isActive` weggelassen oder `false` | `listStations_distinguishesOmittedIsActiveFromFalse` |
| Warnstufen mit Grenzwerten | `warningLevel_boundaries` |
| Standardlimit und Bereich | `listMeasurements_appliesDefaultLimitAndReturnsNewest`, `listMeasurements_rejectsLimitOutsideRange` |
| Leere Liste | `listMeasurements_emptyWhenNothingMatches` |
| Mehrere Messungen im Stream | `subscribe_deliversOnlyNewMeasurementsInOrder` |
| Andere Stationen und Stufen | `subscribe_excludesOtherStationsAndLevels` |
| Aufräumen nach Abbruch | `subscribe_isRemovedAfterClientCancellation` |
| `DEADLINE_EXCEEDED` | `unaryCall_exceedsDeadline` |
| Zeitstempel und Enums | `FloodMonitorMapperTest` |

Zusätzlich getestet: langsamer Client, Deadline eines Streams, Serverstopp, interne Fehler ohne Details, veraltete Messungen.

## 10. Vergleich mit der REST-Schnittstelle

| | REST | gRPC |
|---|---|---|
| Vertrag | entsteht aus dem Controller-Code (OpenAPI) | `.proto` zuerst, Code wird erzeugt |
| Format | JSON oder XML, lesbar | Protobuf, binär |
| Neue Messungen | Web-Client fragt regelmäßig nach | Server sendet über einen offenen Stream |
| Fehler | HTTP-Statuscodes | gRPC-Statuscodes |
| Zeitlimit | Sache des Clients | Deadline wird an den Server übertragen |
| Browser | direkt nutzbar | nur über gRPC-Web und Proxy |
| Testen von Hand | `curl`, Browser, Swagger UI | `grpcurl` oder eigener Client |

**Bewertung für dieses Projekt:** Für das Web-Frontend und schnelle Tests ist REST einfacher. Für die Live-Messwerte passt gRPC besser, weil unnötige Abfragen entfallen und neue Werte sofort ankommen. Typisierte Stubs verhindern außerdem Tippfehler bei Feldnamen zwischen Java und Python. Da beide dieselbe Service-Schicht nutzen, ist der Parallelbetrieb wenig Aufwand.

## 11. Probleme und Lösungen

| Problem | Lösung |
|---|---|
| Das alte Modell hatte Pegel in Metern, der Vertrag verlangt Zentimeter | Umrechnung nur im Mapper, REST bleibt unverändert in Metern |
| `1.1 * 100` ergibt `110.00000000000001` | Rundung auf 0,1 cm |
| Messungen kannten weder Station noch Lufttemperatur | Felder in der Domain ergänzt, in REST erscheinen sie zusätzlich |
| `findLatest` las erst die Größe und dann das Element. Entfernte ein anderer Thread dazwischen alte Einträge, drohte eine `IndexOutOfBoundsException` | Repository vollständig synchronisiert |
| Die Warnstufe einer Station wurde nur im Simulationsschritt erneuert und konnte veralten | Neuberechnung bei jeder Abfrage |
| Domain- und Protobuf-Klassen heißen gleich | Nur der Mapper kennt beide, Domain-Klassen sind dort voll qualifiziert |
| Exceptions aus Service-Methoden treten in `onHalfClose()` auf, nicht in `interceptCall()` | Der Interceptor umschließt auch den Listener |
