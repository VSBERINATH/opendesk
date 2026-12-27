# Runs the 50 OpenDesk test conversations 3 times each.
# Start the app first (mvn spring-boot:run) and make sure Ollama is running.
param([int]$k = 3)

mvn -q compile
if ($LASTEXITCODE -ne 0) { Write-Error "Build failed"; exit 1 }

java -cp target/classes com.opendesk.eval.EvalRunner evals/cases.json $k
