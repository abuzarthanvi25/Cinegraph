# Dedicated Windows fixture acceptance. Does NOT use or reset another Compose project.
$ErrorActionPreference = 'Stop'
$Root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Set-Location $Root
$Compose = @('compose', '-p', 'cinegraph-step6', '-f', 'deploy/local/docker-compose.yml')

function Run-Checked {
    param([string]$Program, [string[]]$Arguments)
    Write-Host ("Running: " + $Program + " " + ($Arguments -join " "))
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program $($Arguments -join ' ') failed (exit $LASTEXITCODE)" }
}

# Check ports before starting anything; never stop an existing app automatically.
$ids = & docker @Compose ps -a -q
if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop first.' }
if ($ids) { throw 'Step 6 containers already exist. Review previous evidence and clean only that fixture before retrying.' }
foreach ($port in @(27017,27018,27019,7474,7687,8080)) {
    if (Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue) {
        throw "Port $port already occupied. Stop the other local service yourself."
    }
}
foreach ($hostName in @('mongo1','mongo2','mongo3')) {
    if ([System.Net.Dns]::GetHostAddresses($hostName).IPAddressToString -notcontains '127.0.0.1') {
        throw "Windows hosts mapping missing for $hostName. See deploy/local/README.md."
    }
}

$env:MONGO_URI = 'mongodb://mongo1:27017,mongo2:27018,mongo3:27019/cinegraph_stage_fixture?replicaSet=rs0&w=majority&journal=true&serverSelectionTimeoutMS=5000'
$env:NEO4J_URI = 'bolt://localhost:7687'
$env:NEO4J_USER = 'neo4j'
$env:NEO4J_PASSWORD = 'local-step6-fixture-password'
$env:JWT_SECRET = 'local-step6-only-signing-secret-not-production'
$env:CINEGRAPH_DISPOSABLE_FIXTURE = '1'
$env:CINEGRAPH_RECOVERY_COMPOSE = 'cinegraph-step6'
$env:CINEGRAPH_TEST_URL = 'http://127.0.0.1:8080'
$env:FIXTURE_MONGO_URI = $env:MONGO_URI
$env:TEST_REPLICA_MONGO_URI = $env:MONGO_URI
$env:TEST_REPLICA_MONGO_BASE = 'mongodb://mongo1:27017,mongo2:27018,mongo3:27019/'
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:ADMIN_USERNAME = ''
$env:ADMIN_PASSWORD = ''
$Evidence = Join-Path $Root 'test-evidence'
New-Item -ItemType Directory -Force $Evidence | Out-Null
Start-Transcript -Path (Join-Path $Evidence 'windows-step6.log') -Force
$BackendProcess = $null
try {
    Run-Checked 'python' @('-m','venv','.venv')
    $Python = Join-Path $Root '.venv\Scripts\python.exe'
    Run-Checked $Python @('-m','pip','install','-r','databases/import/requirements.txt','-r','databases/tests/browser-requirements.txt')
    Run-Checked $Python @('-m','playwright','install','chromium')
    Run-Checked $Python @('-m','unittest','discover','-s','databases/dataset/tests','-v')
    Run-Checked $Python @('-m','unittest','discover','-s','databases/tests','-p','test_*.py','-v')
    Run-Checked 'docker' ($Compose + @('up','-d'))
    Run-Checked $Python @('databases/tests/wait_databases.py')
    $Fixture = Join-Path $env:TEMP ('cinegraph-step6-' + [guid]::NewGuid().ToString('N'))
    Run-Checked $Python @('databases/tests/fixture.py',$Fixture)
    $Run = Join-Path $Fixture 'run'
    Run-Checked $Python @('databases/import/load.py','mongo','--run',$Run,'--database','cinegraph_stage_fixture')
    Push-Location frontend
    try {
        Run-Checked 'npm.cmd' @('ci')
        Run-Checked 'npm.cmd' @('run','lint')
        Run-Checked 'npm.cmd' @('test')
        Run-Checked 'npm.cmd' @('run','build')
    } finally { Pop-Location }
    $Static = Join-Path $Root 'backend/src/main/resources/static'
    $trackedStatic = & git ls-files backend/src/main/resources/static
    if ($trackedStatic) { throw 'Tracked static assets found; review before replacement.' }
    if (Test-Path $Static) { Remove-Item -LiteralPath $Static -Recurse -Force }
    # Run every Java test before installing the generated production welcome page.
    # The absent-build MVC test must run against a genuinely absent frontend build.
    Push-Location backend
    try { Run-Checked '.\mvnw.cmd' @('-B','clean','test') } finally { Pop-Location }
    Run-Checked $Python @('databases/tests/check_test_reports.py','backend/target/surefire-reports')
    New-Item -ItemType Directory -Force $Static | Out-Null
    Copy-Item -Path 'frontend/dist/*' -Destination $Static -Recurse
    Push-Location backend
    # Tests already passed; package without rerunning them against a different classpath.
    try { Run-Checked '.\mvnw.cmd' @('-B','package','-DskipTests') } finally { Pop-Location }
    Run-Checked $Python @('databases/import/load.py','neo4j','--run',$Run,'--database','neo4j')
    Run-Checked $Python @('databases/tests/graph_smoke.py')
    $env:ADMIN_USERNAME = 'fixture_admin'
    $env:ADMIN_PASSWORD = 'local-step6-admin-password'
    $BackendProcess = Start-Process java -ArgumentList @('-jar','backend/target/cinegraph-0.0.1-SNAPSHOT.jar','--spring.profiles.active=prod') -PassThru -NoNewWindow -RedirectStandardOutput (Join-Path $Evidence 'backend.log') -RedirectStandardError (Join-Path $Evidence 'backend-error.log')
    Run-Checked $Python @('databases/tests/wait_application.py')
    foreach ($test in @('account_smoke','smoke','recovery_smoke','browser_smoke')) {
        Run-Checked $Python @("databases/tests/$test.py")
    }
    Write-Host 'PASS Step 6 fixture acceptance. Full-dataset benchmarks and university VM validation are separate.'
} finally {
    if ($BackendProcess -and -not $BackendProcess.HasExited) { Stop-Process -Id $BackendProcess.Id }
    & docker @Compose ps -a | Out-File (Join-Path $Evidence 'compose-status.txt')
    & docker @Compose logs --tail=150 | Out-File (Join-Path $Evidence 'compose.log')
    Stop-Transcript
    Write-Host 'Logs and screenshots: test-evidence. Fixture containers retained for inspection.'
}
