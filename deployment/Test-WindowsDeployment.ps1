# Validate the staged layout and boot the packaged backend against local H2.
[CmdletBinding()]
param([Parameter(Mandatory)][string]$JarPath)
$ErrorActionPreference='Stop'
$jar=(Resolve-Path -LiteralPath $JarPath).Path
$stage=Join-Path ([System.IO.Path]::GetTempPath()) ("wcc migration " + [guid]::NewGuid())
$process=$null
New-Item -ItemType Directory -Path $stage | Out-Null
try {
    foreach($file in 'Install-WccMigration.ps1','Remove-WccMigration.ps1'){
        $tokens=$null
        $errors=$null
        [void][System.Management.Automation.Language.Parser]::ParseFile(
            (Join-Path $PSScriptRoot $file),[ref]$tokens,[ref]$errors)
        if($errors){throw ($errors | Out-String)}
    }
    Copy-Item -LiteralPath $jar -Destination (Join-Path $stage 'migration.jar')
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'WccMigration.xml.example') -Destination (Join-Path $stage 'WccMigration.xml')
    New-Item -ItemType File -Path (Join-Path $stage 'WccMigration.exe') | Out-Null
    & (Join-Path $PSScriptRoot 'Install-WccMigration.ps1') -InstallDirectory $stage -WhatIf
    & {
        function Get-Service {
            param([string]$Name)
            if($Name -ne 'WccMigration'){throw "Unexpected service name: $Name"}
            [pscustomobject]@{ Status='Stopped' }
        }
        & (Join-Path $PSScriptRoot 'Remove-WccMigration.ps1') -InstallDirectory $stage -WhatIf
    }
    $listener=[System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback,0)
    $listener.Start()
    $port=$listener.LocalEndpoint.Port
    $listener.Stop()
    $process=Start-Process -FilePath (Join-Path $env:JAVA_HOME 'bin/java.exe') -WorkingDirectory $stage -PassThru `
        -ArgumentList @('-jar','migration.jar',"--server.port=$port",'--mig.mode=demo','--mig.live-write=false') `
        -RedirectStandardOutput (Join-Path $stage 'app.log') -RedirectStandardError (Join-Path $stage 'app.err.log')
    $dashboard=$null
    for($i=0;$i -lt 45 -and !$process.HasExited;$i++){
        try {
            $dashboard=Invoke-RestMethod -Uri "http://127.0.0.1:$port/api/v1/dashboard" -TimeoutSec 2
            break
        } catch {
            Start-Sleep -Seconds 1
        }
    }
    if($null -eq $dashboard -or $dashboard.liveMigrationEnabled -ne $false){
        Get-Content -Path (Join-Path $stage 'app*.log')
        throw 'Packaged demo backend did not become ready with live migration disabled'
    }
    Write-Host 'PowerShell parse, staged install and removal WhatIf, and Windows demo JAR startup passed.'
} finally {
    if($process -and !$process.HasExited){
        Stop-Process -Id $process.Id
        $process.WaitForExit()
    }
    Remove-Item -LiteralPath $stage -Recurse -Force
}
