# MVP-1: 30-Case Reliability Pilot

MVP-1 evaluates the frozen MVP-0 Agent Runtime on 30 deterministic,
trace-checked customer-service cases.

This is an evaluation stage, not the final eight-tool Agent. It intentionally
keeps the single-turn, four-tool runtime fixed so failures can be attributed to
model decisions, tool arguments, policy, or completion behavior.

## Run

From `mvp-1/`:

```powershell
mvn -q test
mvn -q compile exec:java "-Dexec.args=validate-cases"
$env:DEEPSEEK_API_KEY = "<set in the process environment>"
mvn -q compile exec:java "-Dexec.args=pilot"
```

Do not commit the API key. The Pilot reads it only from
`DEEPSEEK_API_KEY`.

## Output

Each live run writes:

```text
var/runs/<run-id>/traces/*.json
var/runs/<run-id>/pilot-report.json
var/runs/<run-id>/pilot-report.md
```

`var/` is ignored by Git.

## Configuration

```text
DEEPSEEK_BASE_URL=https://api.deepseek.com
DEEPSEEK_API_KEY
DEEPSEEK_MODEL=deepseek-chat
DEEPSEEK_TEMPERATURE=0
DEEPSEEK_TIMEOUT_SECONDS=90
PILOT_CASES_PATH=cases/pilot-cases.json
PILOT_FIXTURE_PATH=fixtures/orders.json
PILOT_DATABASE_PATH=var/pilot.db
PILOT_OUTPUT_DIRECTORY=var/runs
```

The Pilot compiles the frozen MVP-0 sources as its test subject. The future
full Agent must not depend on this relative source path.

See [PILOT_SPEC.md](docs/PILOT_SPEC.md) for the case contract, taxonomy, and
acceptance gates.

See [PILOT_RESULTS.md](docs/PILOT_RESULTS.md) for the recorded 30-case run.
