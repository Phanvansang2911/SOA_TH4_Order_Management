[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$NoFrontend
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$maven = (Get-Command mvn.cmd -ErrorAction Stop).Source
$java = (Get-Command java.exe -ErrorAction Stop).Source
if (-not $NoFrontend) {
    $python = (Get-Command python.exe -ErrorAction Stop).Source
}

$services = [ordered]@{
    'auth-service'      = 3000
    'product-service'   = 3001
    'order-service'     = 3002
    'reporting-service' = 3003
}

$ports = @($services.Values)
if (-not $NoFrontend) { $ports += 3004 }
$listeners = Get-NetTCPConnection -State Listen -ErrorAction SilentlyContinue
$occupied = $listeners | Where-Object { $_.LocalPort -in $ports } | Select-Object -ExpandProperty LocalPort -Unique
if ($occupied) { throw "Port already in use: $($occupied -join ', ')" }

if (-not $env:DB_USERNAME) { $env:DB_USERNAME = 'root' }
if (-not (Test-Path Env:DB_PASSWORD)) {
    $secret = Read-Host 'MySQL password' -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { $env:DB_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

$logs = Join-Path $root 'target/th6-run'
New-Item -ItemType Directory -Force -Path $logs | Out-Null
$processes = @{}
try {
    foreach ($name in $services.Keys) {
        if (-not $SkipBuild) {
            & $maven -f (Join-Path $root "$name/pom.xml") package '-DskipTests'
            if ($LASTEXITCODE) { throw "Build failed for $name" }
        }
    }
    foreach ($name in $services.Keys) {
        $jar = Get-ChildItem -Path (Join-Path $root "$name/target") -Filter "$name-*.jar" |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1
        if (-not $jar) { throw "Missing packaged JAR for $name. Run without SkipBuild." }

        $processes[$name] = Start-Process -FilePath $java -WindowStyle Hidden -PassThru -WorkingDirectory $root `
            -ArgumentList @('-jar', ('"' + $jar.FullName + '"'), "--server.port=$($services[$name])") `
            -RedirectStandardOutput (Join-Path $logs "$name.log") -RedirectStandardError (Join-Path $logs "$name.err.log")
    }
    foreach ($name in $services.Keys) {
        $port = $services[$name]
        $ready = $false
        $deadline = (Get-Date).AddSeconds(100)
        do {
            $processes[$name].Refresh()
            if ($processes[$name].HasExited) { throw "$name exited. See $logs" }
            try {
                $null = Invoke-WebRequest -UseBasicParsing -Uri "http://localhost:$port/v3/api-docs" -TimeoutSec 4
                $ready = $true
            } catch {
                Start-Sleep -Milliseconds 600
            }
        } until ($ready -or (Get-Date) -ge $deadline)
        if (-not $ready) { throw "$name did not start. See $logs" }
        Write-Host "$name (PID $($processes[$name].Id)) http://localhost:$port/swagger-ui.html"
    }
    if (-not $NoFrontend) {
        $directory = Join-Path $root 'frontend'
        $processes['frontend'] = Start-Process -FilePath $python -WindowStyle Hidden -PassThru -WorkingDirectory $root `
            -ArgumentList @('-m', 'http.server', '3004', '--bind', '127.0.0.1', '--directory', ('"' + $directory + '"')) `
            -RedirectStandardOutput (Join-Path $logs 'frontend.log') -RedirectStandardError (Join-Path $logs 'frontend.err.log')
        $ready = $false
        $deadline = (Get-Date).AddSeconds(12)
        do {
            try {
                $null = Invoke-WebRequest -UseBasicParsing -Uri 'http://127.0.0.1:3004' -TimeoutSec 2
                $ready = $true
            } catch {
                if ($processes['frontend'].HasExited) { throw "Frontend exited. See $logs" }
                Start-Sleep -Milliseconds 300
            }
        } until ($ready -or (Get-Date) -ge $deadline)
        if (-not $ready) { throw "Frontend did not start. See $logs" }
        Write-Host "Frontend (PID $($processes['frontend'].Id)) http://127.0.0.1:3004"
    }
    Write-Host "Logs: $logs"
} catch {
    foreach ($process in $processes.Values) {
        if (-not $process.HasExited) { Stop-Process -InputObject $process }
    }
    throw
}
