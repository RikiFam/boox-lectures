param([string]$Toolchain,[switch]$NetworkTest)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Push-Location $PSScriptRoot
try {
if ($Toolchain) {
    $env:JAVA_HOME = Join-Path $Toolchain 'jdk-17'
    $sdk = Join-Path $Toolchain 'android-sdk'
} else {
    $sdk = $env:ANDROID_HOME
}
if (!$env:JAVA_HOME -or !$sdk) { throw 'Set JAVA_HOME and ANDROID_HOME or specify -Toolchain.' }
$env:Path="$env:JAVA_HOME\bin;$env:Path"
$bt="$sdk\build-tools\35.0.0"
$platform="$sdk\platforms\android-35\android.jar"
$out='../build/boox'
$private='../private/boox'
$work="$out/"+[Guid]::NewGuid().ToString('N')
New-Item -ItemType Directory -Force "$work/classes","$work/dex",$private | Out-Null
if (!(Test-Path "$private/sign.jks")) {
    if (!(Test-Path "$private/password")) {
        [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32)) |
          Set-Content "$private/password" -NoNewline -Encoding ascii
    }
    keytool -genkeypair -keystore "$private/sign.jks" -alias lectures -keyalg RSA -keysize 3072 -validity 10000 -dname CN=Lectures -storepass:file "$private/password" -keypass:file "$private/password"
}
$manifest='AndroidManifest.xml'
$name='Lectures'
$src=Get-ChildItem src/*.java | ForEach-Object FullName
if($NetworkTest) {
    $name='Lectures-Test'
    $manifest="$work/AndroidManifest.xml"
    (Get-Content -Raw -Encoding utf8 AndroidManifest.xml).Replace('</manifest>','<instrumentation android:name=".NetworkTest" android:targetPackage="ru.lectures.bridge"/></manifest>') |
        Set-Content -Encoding utf8NoBOM $manifest
    $src+=@(Get-Item tests/NetworkTest.java,tests/PhotoTest.java | ForEach-Object FullName)
}
& "$bt\aapt.exe" package -f -M $manifest -S res -I $platform -J "$work" --custom-package ru.lectures.bridge -F "$work/raw.apk"
javac -encoding UTF-8 --release 11 -cp "$platform" -d "$work/classes" @src "$work/R.java"
jar cf "$work/classes.jar" -C "$work/classes" .
& "$bt\d8.bat" --min-api 30 --lib "$platform" --output "$work/dex" "$work/classes.jar"
Push-Location "$work/dex"
try { & "$bt\aapt.exe" add ../raw.apk classes.dex } finally { Pop-Location }
& "$bt\zipalign.exe" -f 4 "$work/raw.apk" "$work/aligned.apk"
& "$bt\apksigner.bat" sign --ks "$private/sign.jks" --ks-pass "file:$private/password" --out "$out/$name.apk" "$work/aligned.apk"
& "$bt\apksigner.bat" verify "$out/$name.apk"
Get-Item "$out/$name.apk" | Select-Object Name,Length
} finally { Pop-Location }
