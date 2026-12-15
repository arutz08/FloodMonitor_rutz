# Flood Monitor: REST und gRPC

Hochwasser-Frühwarnsystem mit simulierten Messstationen. Ein Spring-Boot-Server stellt dieselben Daten über **REST** (Port 8080, JSON/XML) und **gRPC** (Port 9090) bereit. Ein Python-Client nutzt die gRPC-Schnittstelle direkt.

## Voraussetzungen

- Java 17 (Gradle-Wrapper liegt bei)
- Python 3.11 oder neuer für den Client

## Bauen und testen

```bash
./gradlew clean build

# Run only the tests
./gradlew cleanTest test
```

Die Protobuf-Klassen und gRPC-Stubs entstehen dabei automatisch aus `src/main/proto/flood_monitor.proto`. `protoc` muss nicht installiert sein.

## Server starten

```bash
./gradlew bootRun
```

Anderer Port oder kürzeres Simulationsintervall:

```bash
./gradlew bootRun --args='--grpc.server.port=9191 --simulation.interval=2000'
```

## Client starten

Einmalig einrichten:

```bash
python3 -m venv .venv
# On Windows: .venv\Scripts\activate
source .venv/bin/activate
pip install -r client/requirements.txt
```

Verwenden (die Python-Stubs werden beim ersten Start automatisch erzeugt):

```bash
python client/flood_client.py stations
# Cancel with Ctrl+C
python client/flood_client.py subscribe 1
# Interactive mode
python client/flood_client.py shell
python client/flood_client.py --server localhost:9191 stations
```

## Dokumentation

| Datei | Inhalt |
|---|---|
| [Doc/Architect.md](Doc/Architect.md) | Architektur im Detail, inkl. Strategie für langsame Clients (Englisch) |
| [Doc/Commands.md](Doc/Commands.md) | Befehle für Tests und Vorführung (Englisch) |
| [Doc/GRPC.md](Doc/GRPC.md) | gRPC: Architektur, API, Fehler, Streaming, Tests, Vergleich mit REST |
| [Doc/Cheatsheet_GRPC.md](Doc/Cheatsheet_GRPC.md) | Antworten auf die Fragestellungen mit Quellen |
| [Doc/Transcript_GRPC.txt](Doc/Transcript_GRPC.txt) | Konsolenmitschnitt des Python-Clients |
| [Doc/PROMPTS.md](Doc/PROMPTS.md) | Dokumentation des KI-Einsatzes |
| [Doc/Doc.md](Doc/Doc.md) | REST-Schnittstelle und Simulationsregeln (vorige Übung) |
| [Doc/Fragestellungen.md](Doc/Fragestellungen.md) | Fragestellungen zur REST-Übung |
