param(
    [Alias('SkipBuild')][switch]$SkipTests,
    [Parameter(ValueFromRemainingArguments=$true)][string[]]$MavenArguments
)
$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    $mavenOptions = @('-B', '-ntp')
    if ($SkipTests) { $mavenOptions += '-DskipTests' }
    if ($MavenArguments) { $mavenOptions += $MavenArguments }
    $mavenOptions += 'install'
    $java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin/java.exe' } else { 'java' }
    & $java scripts/Build.java @mavenOptions
    if ($LASTEXITCODE -ne 0) { throw 'Maven application packaging failed' }
} finally { Pop-Location }
