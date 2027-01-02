param(
 [ValidateSet('setup','build','run','bootstrap','reset-mfa','test')][string]$Action='run'
)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path $PSScriptRoot -Parent
Set-Location $projectRoot
if (-not $env:JAVA_HOME) {
 $javaCommand=Get-Command java -ErrorAction SilentlyContinue
 if ($javaCommand) { $env:JAVA_HOME=Split-Path (Split-Path $javaCommand.Source -Parent) -Parent }
 else {
  $portable=Get-ChildItem (Join-Path $projectRoot '..\_scratch\beam-toolchain\jdk') -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
  if (-not $portable) { throw 'Install JDK 21 or set JAVA_HOME.' }
  $env:JAVA_HOME=$portable.FullName
 }
}
$java=Join-Path $env:JAVA_HOME 'bin\java.exe'
if ($Action -in @('build','test')) {
 if (-not (Test-Path 'frontend\node_modules')) {
  Push-Location frontend
  try { npm ci; if ($LASTEXITCODE -ne 0) {throw 'npm ci failed'} } finally { Pop-Location }
 }
 if ($Action -eq 'test') { & .\gradlew.bat test --console=plain } else { & .\gradlew.bat test bootJar --console=plain }
 if ($LASTEXITCODE -ne 0) {throw 'Gradle failed'}
 exit
}
New-Item -ItemType Directory -Force .local,.local\secrets,data | Out-Null
$identity=[System.Security.Principal.WindowsIdentity]::GetCurrent().Name
foreach ($protectedPath in @('.local','data')) {
 & icacls.exe $protectedPath /inheritance:r /grant:r "${identity}:(OI)(CI)F" 'SYSTEM:(OI)(CI)F' | Out-Null
 if ($LASTEXITCODE -ne 0) { throw 'Failed to protect private directory' }
}
$configPath=Join-Path $projectRoot '.local\launch.json'
if (-not (Test-Path $configPath)) {
 $bytes=New-Object byte[] 32
 $rng=[System.Security.Cryptography.RandomNumberGenerator]::Create()
 $rng.GetBytes($bytes);$rng.Dispose()
 @{keystorePassword=[Convert]::ToBase64String($bytes)} | ConvertTo-Json | Set-Content $configPath
}
$config=Get-Content $configPath -Raw | ConvertFrom-Json
$env:BEAM_KEYSTORE_PASSWORD=$config.keystorePassword
$env:BEAM_KEYSTORE='file:'+((Join-Path $projectRoot '.local\localhost.p12') -replace '\\','/')
if (-not $env:BEAM_DATA_DIR) { $env:BEAM_DATA_DIR=Join-Path $projectRoot 'data' }
if (-not $env:BEAM_MASTER_KEY_FILE) { $env:BEAM_MASTER_KEY_FILE=Join-Path $projectRoot '.local\secrets\master.key' }
if (-not (Test-Path '.local\localhost.p12')) {
 & "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -alias beam-local -keyalg RSA -keysize 3072 -validity 365 -storetype PKCS12 -keystore .local\localhost.p12 -storepass:env BEAM_KEYSTORE_PASSWORD -dname 'CN=localhost, OU=Beam local development' -ext 'SAN=dns:localhost,ip:127.0.0.1' -ext 'BC=ca:false'
 if ($LASTEXITCODE -ne 0) { throw 'Certificate creation failed' }
 & "$env:JAVA_HOME\bin\keytool.exe" -exportcert -rfc -alias beam-local -keystore .local\localhost.p12 -storepass:env BEAM_KEYSTORE_PASSWORD -file .local\localhost.crt
 if ($LASTEXITCODE -ne 0) { throw 'Certificate export failed' }
}
if ($Action -eq 'setup') {
 $cert=Import-Certificate -FilePath .local\localhost.crt -CertStoreLocation Cert:\CurrentUser\Root
 Write-Output ('Trusted Beam localhost certificate for current user: '+$cert.Thumbprint)
 exit
}
$jar=Join-Path $projectRoot 'build\libs\beam-0.1.10.jar'
if (-not (Test-Path $jar)) { throw 'Build first: ./scripts/beam.ps1 build' }
switch ($Action) {
 'bootstrap' { & $java '-Ddebug=false' '-Dtrace=false' '-Dlogging.level.org.springframework=INFO' -jar $jar admin bootstrap }
 'reset-mfa' { & $java '-Ddebug=false' '-Dtrace=false' '-Dlogging.level.org.springframework=INFO' -jar $jar admin reset-mfa }
 'run' { & $java '-Ddebug=false' '-Dtrace=false' '-Dlogging.level.org.springframework=INFO' -jar $jar }
}
if ($LASTEXITCODE -ne 0) {throw 'Beam exited with an error'}
