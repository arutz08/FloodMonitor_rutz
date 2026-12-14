# Cheatsheet gRPC

Die Zahlen in eckigen Klammern verweisen auf die [Quellen](#quellen).

### 1. Was ist gRPC, und wie unterscheidet es sich von REST?

gRPC ist ein Open-Source-Framework für Remote Procedure Calls. Der Client ruft Methoden eines entfernten Services über einen generierten Stub auf, als wären sie lokal. [1]

- **REST:** Ressourcen und HTTP-Methoden, z. B. `GET /stations/1`, Antwort als JSON oder XML.
- **gRPC:** Methoden mit typisierten Nachrichten, z. B. `GetStation(GetStationRequest)`, Antwort als Protobuf. Zusätzlich gibt es Streaming. [2]

### 2. Welche Rolle spielt HTTP/2?

HTTP/2 ist der Transport. Jeder RPC ist ein eigener HTTP/2-Stream, viele davon teilen sich eine TCP-Verbindung (Multiplexing). Metadaten stehen in Headern, Nachrichten in DATA-Frames, der gRPC-Status in den Trailern. Flow Control bremst schnelle Sender. [3] [4] [5]

### 3. Was sind Protocol Buffers, und wozu dient die `.proto`-Datei?

Protocol Buffers sind ein sprachneutrales, typisiertes Format zur Serialisierung strukturierter Daten. Die `.proto`-Datei beschreibt Nachrichten und Services. Daraus erzeugt `protoc` Code für Java, Python und andere Sprachen, sie ist also der gemeinsame Vertrag. [6] [7]

### 4. Was wird in Java generiert, was schreibt man selbst?

| Generiert | Selbst geschrieben |
|---|---|
| Nachrichten und Enums mit Buildern | `.proto`-Datei |
| `FloodMonitorServiceImplBase` | Implementierung der RPC-Methoden |
| Stubs (blockierend, asynchron, Future) | Mapper, Fehlerbehandlung, Geschäftslogik |
| Methoden- und Service-Beschreibungen | Start des Servers, Clients, Tests |

[8]

### 5. Wie unterscheiden sich die vier RPC-Arten?

| Art | Anfragen | Antworten | Beispiel |
|---|---|---|---|
| Unary | 1 | 1 | `GetStation` |
| Server-Streaming | 1 | viele | `SubscribeMeasurements` |
| Client-Streaming | viele | 1 | Station lädt gesammelte Messungen hoch |
| Bidirektional | viele | viele | Abonnements laufend ändern, beide Richtungen unabhängig |

Die Reihenfolge innerhalb eines Streams bleibt erhalten. [2]

### 6. Warum müssen Feldnummern stabil bleiben?

Im Binärformat steht die Feldnummer, nicht der Name. Wird eine Nummer geändert oder wiederverwendet, lesen ältere Programme die Daten falsch. Nummern gelöschter Felder sperrt man mit `reserved`. [7]

### 7. Weggelassenes Feld oder Standardwert?

In proto3 ist ein einfaches skalares Feld ohne Presence: Nicht gesetzt und Standardwert (`0`, `false`, `""`) sind nicht unterscheidbar. Mit `optional` entsteht eine Prüfmethode. Felder mit Nachrichtentyp haben immer Presence. [9]

Im Projekt: `optional bool is_active`, dann bedeutet `hasIsActive() == false` „kein Filter“ und `is_active = false` „nur inaktive“.

### 8. gRPC-Statuscodes und HTTP-Statuscodes

gRPC hat eigene Codes (0 bis 16), die zusammen mit einer Beschreibung in den Trailern stehen. Auch ein fehlgeschlagener RPC hat meist den HTTP-Status 200, denn auf HTTP-Ebene war die Übertragung erfolgreich. Der Status kann so auch nach vielen gestreamten Nachrichten noch folgen. [3] [10]

| Fall | gRPC | REST-Übung |
|---|---|---|
| Ungültige Eingabe | `INVALID_ARGUMENT` | 400 |
| Nicht gefunden | `NOT_FOUND` | 404 |
| Interner Fehler | `INTERNAL` | 500 |

### 9. Was sind Deadlines und Cancellation?

- **Deadline:** Zeitpunkt, bis zu dem der Client wartet. Danach endet der Aufruf mit `DEADLINE_EXCEEDED`, auch der Server erfährt davon. Standardmäßig ist keine gesetzt. [11]
- **Cancellation:** vorzeitiger Abbruch durch den Client. Die Serverlogik muss selbst reagieren und ihre Arbeit beenden. [12]

Ohne beides blieben bei langen Streams Registrierungen, Puffer und Verbindungen von Clients bestehen, die niemand mehr nutzt.

### 10. Channel, Stub und Server-Interceptor

- **Channel:** Verbindung zu einem Server samt Verbindungsaufbau und Wiederverbindung. Teuer, daher wiederverwenden. [2] [13]
- **Stub:** generiertes Client-Objekt mit den RPC-Methoden, nutzt einen Channel. [2]
- **Server-Interceptor:** umschließt RPCs für Querschnittsaufgaben wie Logging, Authentifizierung oder Fehlerbehandlung. [14]

### 11. Warum kann ein Browser gRPC nicht wie REST nutzen?

JavaScript im Browser hat keinen ausreichenden Zugriff auf HTTP/2: `fetch` gibt weder Frames noch die Trailer mit dem gRPC-Status frei. gRPC-Web verwendet daher ein angepasstes Protokoll, meist mit einem Proxy wie Envoy. Unterstützt werden dort Unary und Server-Streaming. [15] [16]

### 12. Was ist für einen neuen RPC zu ändern?

1. RPC und Nachrichten in `flood_monitor.proto` ergänzen
2. Build ausführen, Code wird neu erzeugt
3. Logik in `MonitoringService` ergänzen
4. Methode in `FloodMonitorGrpcService` überschreiben
5. Bei neuen Typen den `FloodMonitorMapper`, bei neuen Exceptions den `GrpcExceptionInterceptor` erweitern
6. Befehl im Python-Client ergänzen
7. Tests und Dokumentation ergänzen

Alte Clients funktionieren weiter. Ein neuer Client erhält von einem alten Server `UNIMPLEMENTED`. [10]

### 13. Ist gRPC immer schneller oder besser als REST?

Nein. Vorteile sind wahrscheinlich bei vielen kleinen Nachrichten, strukturierten und numerischen Daten, vielen parallelen Aufrufen und Streaming. Gering ist der Unterschied bei seltenen Aufrufen, oder wenn Datenbank oder Netzwerklatenz dominieren.

REST passt besser für Browser, öffentliche APIs, HTTP-Caching und einfaches Debuggen.

Für einen fairen Vergleich müssen Daten, Parallelität, TLS, Kompression, HTTP-Version und Verbindungswiederverwendung gleich sein. Gemessen werden sollten Latenz (auch p99), Durchsatz, CPU-Last und Datenmenge, nach einer Aufwärmphase der JVM. In diesem Projekt wurde keine Messung durchgeführt. [13] [17]

## Quellen

1. [gRPC: Introduction](https://grpc.io/docs/what-is-grpc/introduction/)
2. [gRPC: Core concepts](https://grpc.io/docs/what-is-grpc/core-concepts/)
3. [gRPC over HTTP/2](https://github.com/grpc/grpc/blob/master/doc/PROTOCOL-HTTP2.md)
4. [RFC 9113: HTTP/2](https://www.rfc-editor.org/rfc/rfc9113)
5. [gRPC: Flow Control](https://grpc.io/docs/guides/flow-control/)
6. [Protocol Buffers: Overview](https://protobuf.dev/overview/)
7. [Protocol Buffers: proto3 Guide](https://protobuf.dev/programming-guides/proto3/)
8. [gRPC Java: Generated code](https://grpc.io/docs/languages/java/generated-code/)
9. [Protocol Buffers: Field Presence](https://protobuf.dev/programming-guides/field_presence/)
10. [gRPC: Status Codes](https://grpc.io/docs/guides/status-codes/)
11. [gRPC: Deadlines](https://grpc.io/docs/guides/deadlines/)
12. [gRPC: Cancellation](https://grpc.io/docs/guides/cancellation/)
13. [gRPC: Performance Best Practices](https://grpc.io/docs/guides/performance/)
14. [gRPC: Interceptors](https://grpc.io/docs/guides/interceptors/)
15. [gRPC-Web: Basics](https://grpc.io/docs/platforms/web/basics/)
16. [The state of gRPC in the browser](https://grpc.io/blog/state-of-grpc-web/)
17. [gRPC: Benchmarking](https://grpc.io/docs/guides/benchmarking/)
