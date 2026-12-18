$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
Set-Location $root

function Test-LocalPort([int]$port) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $iar = $client.BeginConnect("127.0.0.1", $port, $null, $null)
        $ok = $iar.AsyncWaitHandle.WaitOne(400, $false)
        if ($ok -and $client.Connected) {
            $client.EndConnect($iar)
            return $true
        }
        return $false
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

Write-Host "====================================================================" -ForegroundColor Cyan
Write-Host " LNV TurnoDigital · Publicacion en linea via Cloudflare Tunnel" -ForegroundColor Cyan
Write-Host "====================================================================" -ForegroundColor Cyan

# 1. Verificar o iniciar MySQL XAMPP (puerto 3306)
if (-not (Test-LocalPort 3306)) {
    $mysqld = "C:\xampp\mysql\bin\mysqld.exe"
    if (Test-Path $mysqld) {
        Write-Host "[1/4] Iniciando MySQL XAMPP en segundo plano..." -ForegroundColor Yellow
        Start-Process -FilePath $mysqld -ArgumentList "--defaults-file=C:\xampp\mysql\bin\my.ini" -WindowStyle Hidden
        for ($i = 0; $i -lt 30; $i++) {
            if (Test-LocalPort 3306) { break }
            Start-Sleep -Milliseconds 500
        }
        if (Test-LocalPort 3306) {
            Write-Host "      MySQL listo en el puerto 3306." -ForegroundColor Green
        } else {
            Write-Host "      Aviso: MySQL no respondio; Java 21 iniciara en modo memoria." -ForegroundColor DarkYellow
        }
    } else {
        Write-Host "[1/4] XAMPP no encontrado; Java 21 iniciara en modo memoria." -ForegroundColor DarkYellow
    }
} else {
    Write-Host "[1/4] MySQL ya esta activo en el puerto 3306." -ForegroundColor Green
}

# 2. Compilar si falta out/
if (-not (Test-Path "out\com\lnv\turnodigital\ServidorWebTurnoDigital.class")) {
    Write-Host "[2/4] Compilando proyecto Java 21..." -ForegroundColor Yellow
    & "$root\compilar.ps1"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} else {
    Write-Host "[2/4] Clases Java 21 ya compiladas en .\out" -ForegroundColor Green
}

# 3. Iniciar ServidorWebTurnoDigital en 8080 si no esta escuchando
$jdk21Java = "C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot\bin\java.exe"
$javaExe = if (Test-Path $jdk21Java) { $jdk21Java } else { "java" }

if (-not (Test-LocalPort 8080)) {
    Write-Host "[3/4] Iniciando ServidorWebTurnoDigital (Java 21 + Virtual Threads) en :8080..." -ForegroundColor Yellow
    Start-Process -FilePath $javaExe `
        -ArgumentList "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-cp", "out;lib/*", "com.lnv.turnodigital.ServidorWebTurnoDigital", "8080" `
        -WorkingDirectory $root -WindowStyle Minimized
    for ($i = 0; $i -lt 20; $i++) {
        if (Test-LocalPort 8080) { break }
        Start-Sleep -Milliseconds 500
    }
    if (-not (Test-LocalPort 8080)) {
        Write-Error "No se pudo iniciar ServidorWebTurnoDigital en el puerto 8080."
        exit 1
    }
    Write-Host "      Servidor Java 21 activo en http://localhost:8080" -ForegroundColor Green
} else {
    Write-Host "[3/4] Servidor Java 21 ya esta activo en el puerto 8080." -ForegroundColor Green
}

# 4. Lanzar Cloudflare Tunnel HTTPS
$cf = Join-Path $root "tools\cloudflared.exe"
if (-not (Test-Path $cf)) {
    Write-Error "No se encontro $cf. Descarga cloudflared-windows-amd64.exe en tools\cloudflared.exe."
    exit 1
}

Write-Host "[4/4] Abriendo tunel HTTPS publico hacia http://localhost:8080..." -ForegroundColor Cyan
Write-Host "      Copia la URL https://*.trycloudflare.com que aparecera abajo." -ForegroundColor Yellow
Write-Host "      Presiona Ctrl+C cuando termines de exponer para cerrar el tunel." -ForegroundColor Gray
Write-Host "====================================================================" -ForegroundColor Cyan

& $cf tunnel --url http://localhost:8080
