# WorkflowEngine

## Running the roles

Package the executable JAR, then start the API and any number of workers:

```bash
mvn -f engine-server/pom.xml -DskipTests package
./scripts/run-api.sh
./scripts/run-worker.sh
./scripts/run-worker.sh
./scripts/run-worker.sh
```

`JAR` and `JAVA_OPTS` may be overridden for either script:

```bash
JAR=engine-server/target/engine-server-0.0.1-SNAPSHOT.jar JAVA_OPTS=-Xmx256m ./scripts/run-api.sh
JAR=engine-server/target/engine-server-0.0.1-SNAPSHOT.jar JAVA_OPTS=-Xmx256m ./scripts/run-worker.sh
```

Worker lease settings:

- `engine.worker.lease-seconds` (default `30`)
- `engine.worker.heartbeat-seconds` (default `10`)