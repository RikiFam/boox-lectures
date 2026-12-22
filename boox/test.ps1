param([string]$Toolchain)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Push-Location $PSScriptRoot
try {
    $jdk = if ($Toolchain) { Join-Path $Toolchain 'jdk-17' } else { $env:JAVA_HOME }
    if (!$jdk) { throw 'Set JAVA_HOME or specify -Toolchain.' }
    $out='../build/boox-lab/classes'
    New-Item -ItemType Directory -Force $out | Out-Null
    & "$jdk\bin\javac.exe" -encoding UTF-8 --release 11 -d $out src/ParcelStore.java tests/StoreTest.java
    & "$jdk\bin\java.exe" -cp $out ru.lectures.bridge.StoreTest
} finally { Pop-Location }
