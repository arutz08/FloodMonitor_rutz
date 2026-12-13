# Flood Monitor: REST und gRPC

Hochwasser-Frühwarnsystem mit simulierten Messstationen. Ein Spring-Boot-Server stellt dieselben Daten über **REST** (Port 8080, JSON/XML) und **gRPC** (Port 9090) bereit. Ein Python-Client nutzt die gRPC-Schnittstelle direkt.

## Voraussetzungen

- Java 17 (Gradle-Wrapper liegt bei)
- Python 3.11 oder neuer für den Client

## Bauen und testen

```bash
./gradlew clean build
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
source .venv/bin/activate          # Windows: .venv\Scripts\activate
pip install -r client/requirements.txt
```

Verwenden (die Python-Stubs werden beim ersten Start automatisch erzeugt):

```bash
python client/flood_client.py stations
python client/flood_client.py subscribe 1        # Abbruch mit Strg+C
python client/flood_client.py shell              # interaktiver Modus
python client/flood_client.py --server localhost:9191 stations
```

## Dokumentation

| Datei | Inhalt |
|---|---|
| [Doc/GRPC.md](Doc/GRPC.md) | gRPC: Architektur, API, Fehler, Streaming, Tests, Vergleich mit REST |
| [Doc/Cheatsheet_GRPC.md](Doc/Cheatsheet_GRPC.md) | Antworten auf die Fragestellungen mit Quellen |
| [Doc/Transcript_GRPC.txt](Doc/Transcript_GRPC.txt) | Konsolenmitschnitt des Python-Clients |
| [Doc/PROMPTS.md](Doc/PROMPTS.md) | Dokumentation des KI-Einsatzes |
| [Doc/Doc.md](Doc/Doc.md) | REST-Schnittstelle und Simulationsregeln (vorige Übung) |
| [Doc/Fragestellungen.md](Doc/Fragestellungen.md) | Fragestellungen zur REST-Übung |
