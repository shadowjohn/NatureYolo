$ErrorActionPreference = 'Stop'

$root = Split-Path $PSScriptRoot -Parent
$sizes = [ordered]@{
  ldpi = 81
  mdpi = 108
  hdpi = 162
  xhdpi = 216
  xxhdpi = 324
  xxxhdpi = 432
}

foreach ($entry in $sizes.GetEnumerator()) {
  $path = Join-Path $root "android/app/src/main/res/mipmap-$($entry.Key)/ic_launcher_foreground.png"
  $bytes = [IO.File]::ReadAllBytes($path)
  $width = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes, 16))
  $height = [Net.IPAddress]::NetworkToHostOrder([BitConverter]::ToInt32($bytes, 20))
  if ($width -ne $entry.Value -or $height -ne $entry.Value) {
    throw "$path is ${width}x${height}; expected $($entry.Value)x$($entry.Value)"
  }
}

foreach ($name in 'ic_launcher.xml', 'ic_launcher_round.xml') {
  $xml = Get-Content -Raw (Join-Path $root "android/app/src/main/res/mipmap-anydpi-v26/$name")
  if ($xml -match '<inset' -or $xml -notmatch '<background android:drawable="@color/ic_launcher_background"\s*/>' -or $xml -notmatch '<foreground android:drawable="@mipmap/ic_launcher_foreground"\s*/>') {
    throw "$name must use direct adaptive icon layers without an extra inset"
  }
}

$runner = Get-Content -Raw (Join-Path $root 'run.bat')
foreach ($pattern in '%ProgramFiles%\Java\jdk-*', '%ProgramFiles%\Eclipse Adoptium\jdk-*', '%ProgramFiles%\Microsoft\jdk-*') {
  if (-not $runner.Contains($pattern)) { throw "run.bat does not search $pattern" }
}
if ($runner -notmatch 'call :check_java') { throw 'run.bat must validate every JDK candidate' }

$readme = Get-Content -Raw (Join-Path $root 'README.md')
if ($readme -notmatch 'cd ios/App[\s\S]*?cd \.\./\.\.[\s\S]*?swiftc ios/Checks/') {
  throw 'README must return to the repository root before the Swift self-check'
}

Write-Host '[OK] Android branding, Java discovery, and README paths are valid.'
