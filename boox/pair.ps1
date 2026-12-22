param([int]$BooxPort=5037,[int]$PhonePort=5037,[string]$PhoneModel='SO_51C')
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
Push-Location $PSScriptRoot
try {
function Get-LectureTarget([int]$port,[string]$model) {
    $items=@(adb -P $port devices -l | Where-Object {$_ -match "\sdevice\s.*model:$([regex]::Escape($model))\s"})
    if ($items.Count -ne 1) {throw "Expected exactly one $model on ADB $port"}
    return ($items[0] -split '\s+')[0]
}
$boox=Get-LectureTarget $BooxPort 'NoteAir3C'
$xperia=Get-LectureTarget $PhonePort $PhoneModel
$base='/sdcard/Android/data/ru.lectures.bridge/files'
New-Item -ItemType Directory -Force '../build/boox-lab' | Out-Null
Set-Location '../build/boox-lab'
adb -P $BooxPort -s $boox exec-out cat "$base/device.cer" > reader.cer
adb -P $PhonePort -s $xperia exec-out cat "$base/device.cer" > phone.cer
foreach ($cert in 'reader.cer','phone.cer') {
    $file=Get-Item $cert
    if($file.Length -lt 128 -or $file.Length -gt 4096) {throw "Invalid certificate $cert"}
    $parsed=[System.Security.Cryptography.X509Certificates.X509Certificate2]::new($file.FullName)
    $parsed.Dispose()
}
if((Get-FileHash phone.cer).Hash -eq (Get-FileHash reader.cer).Hash) {throw 'Expected two devices'}
adb -P $BooxPort -s $boox push phone.cer "$base/pair.cer"
adb -P $PhonePort -s $xperia push reader.cer "$base/pair.cer"
} finally { Pop-Location }
