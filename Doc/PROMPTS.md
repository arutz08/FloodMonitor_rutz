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

## 2026-12-14

**Prompt (Schreibweise unverändert):**

> @Claude.md add commments in englisch intead of german a comment always needsto beabove the code line and not to be on the same line. I also want a Architect.md where you explain the architect of the codedetaild and easy to understand also wrtie this part into it Document your slow-client strategy. A bounded queue that terminates the subscription with RESOURCE_EXHAUSTED when full is an acceptable solution.
>
> If a station becomes inactive or offline, the subscription may remain open without new measurements until generation resumes. Moreover I need a md with commands i need to shoe case the gRPC stuff and the python client. Also ckeck that the structure is like un 7.Structure the architecture. Also fix the automatic testingso i can run the tests also write the command for that in the md. And also check that the Requirements for predominantly fulfilled and fully fulfilled are implemented

**Von der KI geändert:**

| Schritt | Ergebnis |
|---|---|
| Kommentare | Im Quellcode auf Englisch übersetzt und über die jeweilige Codezeile gesetzt |
| Tests | Fehlende Imports in `SimulationServiceTest` ergänzt, falsches Unterprojekt `src:test:java` aus `settings.gradle` entfernt |
| Struktur | Ordner `Repository` in `repository` umbenannt, damit er zum Package passt |
| Dokumentation | `Architect.md` und `Commands.md` erstellt, `README.md` ergänzt |

## Eigene Prüfung und Änderungen

_Von mir auszufüllen: was ich geprüft, geändert oder verworfen habe, und weitere Prompts._
