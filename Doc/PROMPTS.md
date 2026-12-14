# Dokumentation des KI-Einsatzes

**Werkzeug:** Claude Code (Modell Claude Opus 5.5)

## 2026-12-13

**Prompt (Auszug, Schreibweise unverändert):**

> @Claude.md that is my task i need to implement grpc to my project please do the task step by step […]

Mitgegeben wurde die vollständige Aufgabenstellung (`Claude.md`).

**Von der KI in diesem einen Durchgang erstellt:**

| Schritt | Ergebnis |
|---|---|
| Analyse | Bestehenden REST-Code und Tests gelesen und ausgeführt |
| Build und Vertrag | `build.gradle`, `flood_monitor.proto` |
| Service-Schicht | `MonitoringService`, `MeasurementFeed`, Anpassungen an Simulation, Repository, Modell und Controller |
| gRPC-Server | alle Klassen im Package `grpc` |
| Tests | `FloodMonitorGrpcIntegrationTest`, `FloodMonitorMapperTest`, Anpassung der bestehenden Tests |
| Client | `client/` |
| Dokumentation | `README.md`, `GRPC.md`, `Cheatsheet_GRPC.md`, diese Datei |

**Prüfung durch die KI:** `./gradlew clean build` im Projekt und in einer sauberen Kopie, Python-Client gegen den laufenden Server (siehe `Transcript_GRPC.txt`).

Grundlage war die selbst erstellte REST-Übung (Simulation, Warnstufen, REST-Controller, Web-Client).

## Eigene Prüfung und Änderungen

_Von mir auszufüllen: was ich geprüft, geändert oder verworfen habe, und weitere Prompts._
