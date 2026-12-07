# End-to-end Windows proof of the in-app updater.
#
# Hop 1 installs the previous release, starts that app, and runs the helper that release
# actually runs: current directory stays the install folder, and setup.exe is started with
# no WorkingDirectory of its own. That is the same setup entry (performInstall) the full
# installer uses, so a failure there is the shared swap. The app is still running when the
# helper starts; the helper waits for it to exit, as the app does by exiting after it launches
# the helper. The installed files must then be the fixed build, and the helper must have
# started the app again.
#
# Hop 2 starts from that fixed build and updates it to a dummy later version with the fixed
# helper, which leaves the install folder before setup runs.
param(
    [string]$PreviousSetup = '',
    [string]$FixedSetup = '',
    [string]$FixedVersion = '',
    [string]$InstallDir = (Join-Path $env:LOCALAPPDATA 'YarmiplayTV')
)

$ErrorActionPreference = 'Stop'
$evidenceDir = Join-Path $env:RUNNER_TEMP 'inapp-evidence'
New-Item -ItemType Directory -Force -Path $evidenceDir | Out-Null
$evidence = Join-Path $evidenceDir 'evidence.txt'

function Write-Evidence([string]$Line) {
    $stamp = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
    $row = "$stamp $Line"
    Add-Content -LiteralPath $evidence -Value $row
    Write-Host $row
}

function Stop-Yarmiplay {
    $procs = @(Get-Process -Name 'YarmiplayTV', 'YarmiplayTV-app' -ErrorAction SilentlyContinue)
    foreach ($proc in $procs) {
        & taskkill.exe /PID $proc.Id /T /F 2>$null | Out-Null
    }
    if ($procs.Count -gt 0) { Start-Sleep -Seconds 2 }
}

function Invoke-Setup([string]$Exe, [string]$Dir, [string]$Label) {
    Write-Evidence "running $Label : $Exe"
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $Exe
    $psi.Arguments = '--silent --dir "' + $Dir + '"'
    $psi.UseShellExecute = $false
    $proc = [System.Diagnostics.Process]::Start($psi)
    if (-not $proc.WaitForExit(600000)) {
        & taskkill.exe /PID $proc.Id /T /F 2>$null | Out-Null
        throw "$Label timed out"
    }
    Write-Evidence "$Label exit=$($proc.ExitCode)"
    if ($proc.ExitCode -notin 0, 3010) { throw "$Label failed: exit $($proc.ExitCode)" }
}

function Get-AppVersion([string]$Exe, [string]$Dir) {
    $out = Join-Path $evidenceDir ("version-out-" + [guid]::NewGuid().ToString('n') + '.txt')
    $err = Join-Path $evidenceDir ("version-err-" + [guid]::NewGuid().ToString('n') + '.txt')
    $proc = Start-Process -FilePath $Exe -ArgumentList '--version' -WorkingDirectory $Dir -Wait -PassThru -NoNewWindow `
        -RedirectStandardOutput $out -RedirectStandardError $err
    $text = ((Get-Content -Raw -ErrorAction SilentlyContinue $out) + (Get-Content -Raw -ErrorAction SilentlyContinue $err)).Trim()
    Write-Evidence "version exit=$($proc.ExitCode) text=[$text]"
    return $text
}

function Start-InstalledApp([string]$Exe, [string]$Dir) {
    # The shortcut's working directory is the install folder. The running app then inherits that
    # to the updater helper. Hold it the same way, long enough to load the runtime.
    $proc = Start-Process -FilePath $Exe -WorkingDirectory $Dir -PassThru
    $deadline = (Get-Date).AddSeconds(25)
    do {
        Start-Sleep -Milliseconds 500
        $proc.Refresh()
        if ($proc.HasExited) { throw "the app exited before the update started (exit $($proc.ExitCode))" }
        $alive = @(Get-Process -Name 'YarmiplayTV', 'YarmiplayTV-app' -ErrorAction SilentlyContinue)
        if ($alive.Count -gt 0 -and ((Get-Date) - $proc.StartTime).TotalSeconds -ge 3) { break }
    } while ((Get-Date) -lt $deadline)
    $proc.Refresh()
    if ($proc.HasExited) { throw "the app exited before the update started (exit $($proc.ExitCode))" }
    Write-Evidence "app is running pid=$($proc.Id) from $Exe"
    return $proc
}

function New-DummySetup([string]$SourceExe, [string]$FromVersion, [string]$ToVersion) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $work = Join-Path $env:RUNNER_TEMP 'dummy-setup'
    if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $work | Out-Null
    $fs = [System.IO.File]::Open($SourceExe, 'Open', 'Read', 'Read')
    try {
        if ($fs.Length -lt 16) { throw 'setup is too small' }
        $fs.Seek(-16, 'End') | Out-Null
        $tail = New-Object byte[] 16
        if ($fs.Read($tail, 0, 16) -ne 16) { throw 'setup footer is short' }
        $magic = [System.Text.Encoding]::ASCII.GetString($tail, 8, 8)
        if ($magic -ne 'YPTVZIP1') { throw "setup footer is $magic" }
        $zipLen = [BitConverter]::ToInt64($tail, 0)
        if ($zipLen -le 0 -or $zipLen -gt ($fs.Length - 16)) { throw "setup zip length $zipLen is wrong" }
        $stubLen = $fs.Length - 16 - $zipLen
        $fs.Seek(0, 'Begin') | Out-Null
        $stubPath = Join-Path $work 'stub.exe'
        $stubOut = [System.IO.File]::Create($stubPath)
        try {
            $buf = New-Object byte[] (1024 * 1024)
            $left = $stubLen
            while ($left -gt 0) {
                $n = $fs.Read($buf, 0, [Math]::Min($buf.Length, [int]$left))
                if ($n -le 0) { throw 'stub copy ended early' }
                $stubOut.Write($buf, 0, $n)
                $left -= $n
            }
        } finally { $stubOut.Close() }
        $zipPath = Join-Path $work 'image.zip'
        $zipOut = [System.IO.File]::Create($zipPath)
        try {
            $buf = New-Object byte[] (1024 * 1024)
            $left = $zipLen
            while ($left -gt 0) {
                $n = $fs.Read($buf, 0, [Math]::Min($buf.Length, [int]$left))
                if ($n -le 0) { throw 'zip copy ended early' }
                $zipOut.Write($buf, 0, $n)
                $left -= $n
            }
        } finally { $zipOut.Close() }
    } finally { $fs.Close() }

    $image = Join-Path $work 'image'
    [System.IO.Compression.ZipFile]::ExtractToDirectory($zipPath, $image)
    $needle = "yarmiplaytv.version=$FromVersion"
    $repl = "yarmiplaytv.version=$ToVersion"
    $changed = 0
    $utf8 = New-Object System.Text.UTF8Encoding $false
    Get-ChildItem -LiteralPath $image -Recurse -Filter '*.cfg' | ForEach-Object {
        $bytes = [System.IO.File]::ReadAllBytes($_.FullName)
        $text = $utf8.GetString($bytes)
        $encoding = $utf8
        if (-not $text.Contains($needle)) {
            $text = [System.Text.Encoding]::Unicode.GetString($bytes)
            $encoding = [System.Text.Encoding]::Unicode
        }
        if ($text.Contains($needle)) {
            [System.IO.File]::WriteAllText($_.FullName, $text.Replace($needle, $repl), $encoding)
            $changed++
        }
    }
    if ($changed -lt 1) { throw "no cfg named version $FromVersion" }
    $newZip = Join-Path $work 'repack.zip'
    [System.IO.Compression.ZipFile]::CreateFromDirectory($image, $newZip)
    $packed = [System.IO.File]::ReadAllBytes($newZip)
    $dest = Join-Path $work "YarmiplayTV-$ToVersion-setup.exe"
    $out = [System.IO.File]::Create($dest)
    try {
        $stubBytes = [System.IO.File]::ReadAllBytes($stubPath)
        $out.Write($stubBytes, 0, $stubBytes.Length)
        $out.Write($packed, 0, $packed.Length)
        $len = [BitConverter]::GetBytes([int64]$packed.LongLength)
        $out.Write($len, 0, 8)
        $magicBytes = [System.Text.Encoding]::ASCII.GetBytes('YPTVZIP1')
        $out.Write($magicBytes, 0, $magicBytes.Length)
    } finally { $out.Close() }
    Write-Evidence "dummy setup $dest ($changed cfg files, version $ToVersion)"
    return $dest
}

# The helper process. Its current directory is set by the parent to the install folder.
if ($env:YPTV_HELPER_MODE) {
    $dir = $env:YPTV_DIR
    $setup = $env:YPTV_SETUP
    $exe = $env:YPTV_EXE
    $appPid = [int]$env:YPTV_APP_PID
    $result = $env:YPTV_RESULT
    $mode = $env:YPTV_HELPER_MODE
    function Save-Result([int]$Code, [string]$Detail, [string]$Cwd, [int]$RelaunchPid) {
        @(
            "exit=$Code",
            "detail=$Detail",
            "cwd=$Cwd",
            "relaunch=$RelaunchPid",
            "mode=$mode"
        ) | Set-Content -LiteralPath $result -Encoding utf8
    }
    try {
        # 3.6.0 and 3.6.1: wait for the app, stay in the install folder, start setup with no directory of its own.
        Wait-Process -Id $appPid -ErrorAction SilentlyContinue
        Get-Process -Name 'YarmiplayTV', 'YarmiplayTV-app' -ErrorAction SilentlyContinue | Wait-Process -ErrorAction SilentlyContinue
        if ($mode -eq 'fixed') {
            $deadline = (Get-Date).AddSeconds(30)
            do {
                $busy = @(Get-CimInstance Win32_Process -ErrorAction SilentlyContinue | Where-Object {
                    $_.ProcessId -ne $PID -and $_.ExecutablePath -and
                    ($_.ExecutablePath.TrimEnd('\') -eq $dir.TrimEnd('\') -or $_.ExecutablePath.StartsWith($dir.TrimEnd('\') + '\', [System.StringComparison]::OrdinalIgnoreCase))
                })
                if ($busy.Count -eq 0) { break }
                Start-Sleep -Milliseconds 500
            } while ((Get-Date) -lt $deadline)
            # Set-Location does not change the process directory Windows checks during a rename.
            Set-Location -LiteralPath $env:TEMP
            [System.IO.Directory]::SetCurrentDirectory($env:TEMP)
        }
        Start-Sleep -Seconds 2
        $cwd = [System.IO.Directory]::GetCurrentDirectory()
        $cwdFull = [System.IO.Path]::GetFullPath($cwd).TrimEnd('\')
        if ($mode -eq 'old' -and $cwdFull -ine [System.IO.Path]::GetFullPath($dir).TrimEnd('\')) {
            throw "3.6.1 helper current directory is $cwd"
        }
        if ($mode -eq 'fixed' -and $cwdFull -ine [System.IO.Path]::GetFullPath($env:TEMP).TrimEnd('\')) {
            throw "fixed helper current directory is $cwd"
        }
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $setup
        $psi.Arguments = '--silent --dir "' + $dir + '"'
        $psi.UseShellExecute = $false
        $setupProc = [System.Diagnostics.Process]::Start($psi)
        $setupProc.WaitForExit()
        $code = $setupProc.ExitCode
        $detail = ''
        $status = Join-Path $env:LOCALAPPDATA 'YarmiplayTV\update-status.txt'
        if ($code -notin 0, 3010 -and (Test-Path -LiteralPath $status)) {
            $detail = ((Get-Content -LiteralPath $status -Raw -ErrorAction SilentlyContinue) + '').Trim()
        }
        $relaunchPid = 0
        if ($code -in 0, 3010) {
            $relaunch = New-Object System.Diagnostics.ProcessStartInfo
            $relaunch.FileName = $exe
            $relaunch.UseShellExecute = $false
            $started = [System.Diagnostics.Process]::Start($relaunch)
            if ($started) { $relaunchPid = $started.Id }
        }
        Save-Result $code $detail $cwd $relaunchPid
        exit $code
    } catch {
        Save-Result 1 $_.Exception.Message (Get-Location).Path 0
        exit 1
    }
}

if (-not $PreviousSetup -or -not $FixedSetup -or -not $FixedVersion) {
    throw 'PreviousSetup, FixedSetup, and FixedVersion are required'
}
$previousVersion = '3.6.1'
if ($FixedVersion -notmatch '^(\d+)\.(\d+)\.(\d+)$') { throw "bad version $FixedVersion" }
$dummyVersion = '{0}.{1}.{2}' -f $Matches[1], $Matches[2], ([int]$Matches[3] + 1)
$log = Join-Path (Split-Path -Parent $InstallDir) ((Split-Path -Leaf $InstallDir) + '-update.log')

try {
    Write-Evidence "install dir $InstallDir"
    Write-Evidence "previous $PreviousSetup"
    Write-Evidence "fixed $FixedSetup version $FixedVersion dummy $dummyVersion"
    Stop-Yarmiplay
    if (Test-Path -LiteralPath $InstallDir) { Remove-Item -LiteralPath $InstallDir -Recurse -Force }
    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }

    Invoke-Setup $PreviousSetup $InstallDir 'install previous release'
    $exe = Join-Path $InstallDir 'YarmiplayTV.exe'
    if (-not (Test-Path -LiteralPath $exe)) { throw "previous install has no $exe" }
    $installed = Get-AppVersion $exe $InstallDir
    if ($installed -notmatch [regex]::Escape("YarmiplayTV $previousVersion")) {
        throw "expected $previousVersion, got [$installed]"
    }

    function Invoke-InAppUpdate([string]$Mode, [string]$Setup, [string]$ExpectVersion) {
        $app = Start-InstalledApp $exe $InstallDir
        Write-Evidence "update mode=$Mode while app pid=$($app.Id) is running, expecting $ExpectVersion"
        $result = Join-Path $evidenceDir "helper-$Mode.txt"
        if (Test-Path -LiteralPath $result) { Remove-Item -LiteralPath $result -Force }
        $env:YPTV_HELPER_MODE = $Mode
        $env:YPTV_DIR = $InstallDir
        $env:YPTV_SETUP = $Setup
        $env:YPTV_EXE = $exe
        $env:YPTV_APP_PID = "$($app.Id)"
        $env:YPTV_RESULT = $result
        $helper = Start-Process -FilePath "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" `
            -WorkingDirectory $InstallDir -PassThru `
            -ArgumentList @('-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-File', $PSCommandPath)
        Start-Sleep -Seconds 2
        $app.Refresh()
        if ($app.HasExited) { throw "app pid $($app.Id) exited before the helper could see it running" }
        Write-Evidence "helper pid=$($helper.Id) is waiting; app pid=$($app.Id) is still running"
        Stop-Yarmiplay
        if (-not $helper.WaitForExit(720000)) {
            & taskkill.exe /PID $helper.Id /T /F 2>$null | Out-Null
            throw "helper $Mode timed out"
        }
        $helperText = if (Test-Path -LiteralPath $result) { (Get-Content -Raw -LiteralPath $result).Trim() } else { '' }
        Write-Evidence "helper ${Mode} exit=$($helper.ExitCode) $helperText"
        if ($helper.ExitCode -notin 0, 3010) { throw "in-app update $Mode failed: exit $($helper.ExitCode) $helperText" }
        $deadline = (Get-Date).AddSeconds(30)
        $relaunched = @()
        do {
            $relaunched = @(Get-Process -Name 'YarmiplayTV', 'YarmiplayTV-app' -ErrorAction SilentlyContinue)
            if ($relaunched.Count -gt 0) { break }
            Start-Sleep -Milliseconds 500
        } while ((Get-Date) -lt $deadline)
        if ($relaunched.Count -eq 0) { throw "the helper did not relaunch the app after $Mode" }
        Write-Evidence ("relaunched " + (($relaunched | ForEach-Object { "$($_.ProcessName)=$($_.Id)" }) -join ', '))
        Start-Sleep -Seconds 2
        $relaunched | ForEach-Object { $_.Refresh() }
        $still = @($relaunched | Where-Object { -not $_.HasExited })
        if ($still.Count -eq 0) { throw "relaunched app exited immediately after $Mode" }
        # --version is a second process. Stop the relaunched GUI first so it cannot lock the tree.
        Stop-Yarmiplay
        $text = Get-AppVersion $exe $InstallDir
        if ($text -notmatch [regex]::Escape("YarmiplayTV $ExpectVersion")) {
            throw "after $Mode expected $ExpectVersion, got [$text]"
        }
        $cfg = Join-Path $InstallDir 'app\YarmiplayTV.cfg'
        $cfgBytes = [System.IO.File]::ReadAllBytes($cfg)
        if ($cfgBytes.Length -eq 0 -or -not ($cfgBytes | Where-Object { $_ -ne 0 })) { throw "cfg is empty after $Mode" }
        if (-not (Test-Path -LiteralPath (Join-Path $InstallDir 'runtime'))) { throw "runtime is missing after $Mode" }
        if (-not (Test-Path -LiteralPath $log)) { throw "update log was not written: $log" }
        $logText = Get-Content -Raw -LiteralPath $log
        Copy-Item -LiteralPath $log -Destination (Join-Path $evidenceDir "update-$Mode.log") -Force
        Write-Evidence "log after ${Mode}: $($logText.Trim())"
        if ($logText -notmatch 'The new version is in place') { throw "swap did not record success after $Mode" }
        if ($Mode -eq 'old' -and $logText -notmatch 'Replacing files in place') {
            throw "3.6.1 helper was able to rename the install folder; the owner's failure is that rename"
        }
    }

    Invoke-InAppUpdate 'old' $FixedSetup $FixedVersion
    $dummy = New-DummySetup $FixedSetup $FixedVersion $dummyVersion
    if (Test-Path -LiteralPath $log) { Remove-Item -LiteralPath $log -Force }
    Invoke-InAppUpdate 'fixed' $dummy $dummyVersion
    Write-Evidence 'in-app updates succeeded'
    exit 0
} catch {
    Write-Evidence "FAILED $($_.Exception.Message)"
    if (Test-Path -LiteralPath $log) {
        Copy-Item -LiteralPath $log -Destination (Join-Path $evidenceDir 'update-failure.log') -Force
        Write-Evidence ("log: " + (Get-Content -Raw -LiteralPath $log))
    }
    exit 1
} finally {
    Stop-Yarmiplay
    Remove-Item Env:YPTV_HELPER_MODE -ErrorAction SilentlyContinue
}
