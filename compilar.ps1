$jdk21Bin = "C:\Program Files\Microsoft\jdk-21.0.12.101-hotspot\bin"
$javac = if (Test-Path "$jdk21Bin\javac.exe") { "$jdk21Bin\javac.exe" } else { "javac" }

New-Item -ItemType Directory -Force -Path "out","qrs" | Out-Null

Write-Host "Compilando con: $javac" -ForegroundColor Cyan
$sources = Get-ChildItem -Path "src" -Filter "*.java" -Recurse | ForEach-Object { $_.FullName }
& $javac -encoding UTF-8 -cp "lib/*" -d out $sources

if ($LASTEXITCODE -eq 0) {
  Write-Host "Compilación exitosa en .\out" -ForegroundColor Green
} else {
  exit $LASTEXITCODE
}
