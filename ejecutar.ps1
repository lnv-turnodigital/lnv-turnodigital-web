param(
  [ValidateSet("simulacion", "forkjoin", "bd", "web")]
  [string]$Modo = "simulacion"
)

$jdk21Bin = "C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot\bin"
$java = if (Test-Path "$jdk21Bin\java.exe") { "$jdk21Bin\java.exe" } else { "java" }

if (-not (Test-Path "out\com\lnv\turnodigital\MainSimulacion.class")) {
  & "$PSScriptRoot\compilar.ps1"
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

$cp = "out;lib/*"
switch ($Modo) {
  "simulacion" { & $java "-Dfile.encoding=UTF-8" -cp $cp com.lnv.turnodigital.MainSimulacion }
  "forkjoin"   { & $java "-Dfile.encoding=UTF-8" -cp $cp com.lnv.turnodigital.EstadisticasForkJoin }
  "bd"         { & $java "-Dfile.encoding=UTF-8" -cp $cp com.lnv.turnodigital.PruebasEstresBD }
  "web"        { & $java "-Dfile.encoding=UTF-8" -cp $cp com.lnv.turnodigital.ServidorWebTurnoDigital 8080 }
}
