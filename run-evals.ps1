# Runs the 59 OpenDesk test conversations (k times each, default 1).
# Start the app first (mvn spring-boot:run) and make sure Ollama is running.
param([int]$k = 1)

mvn -q compile
if ($LASTEXITCODE -ne 0) { Write-Error "Build failed"; exit 1 }

java -cp target/classes com.opendesk.eval.EvalRunner evals/cases.json $k
