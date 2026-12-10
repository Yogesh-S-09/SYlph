<#
.SYNOPSIS
    Sets up Sylph's permanent release signing key and writes keystore.properties.

.DESCRIPTION
    Sylph 0.1 - 0.2 were signed with Android Studio's debug key on the developer's PC
    (%USERPROFILE%\.android\debug.keystore). An APK only updates an installed app when it is
    signed with the same key, so that key becomes the permanent release key:

    - First run: copies the key into its own keystore (default
      %USERPROFILE%\.keystores\sylph-release.jks, alias "sylph") under a password you choose.
    - New PC: restore sylph-release.jks from your backup to that path (or pass -Keystore) and
      run this again. It only asks for the password and writes keystore.properties.

    keystore.properties (git-ignored, repository root) tells Gradle how to sign release builds.
    Without it, release builds come out unsigned.

    Back up the keystore file and its password. Without them no later version can update the
    app on anyone's phone.

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts\setup-release-signing.ps1
#>
param(
    [string]$Keystore = (Join-Path $env:USERPROFILE ".keystores\sylph-release.jks"),
    [string]$Alias = "sylph"
)

# SHA-256 of the certificate every published Sylph APK carries.
$Expected = "CB:57:1F:E5:32:AF:7D:65:D0:59:D8:26:D7:1B:34:5E:69:BE:1D:FE:9D:EE:43:FA:5D:B2:95:CB:AA:B0:0D:1E"

$repo = Split-Path -Parent $PSScriptRoot

function Stop-Setup([string]$message) {
    Write-Host ""
    Write-Host $message -ForegroundColor Red
    exit 1
}

function Find-Keytool {
    $candidates = @(
        "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe",
        $(if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\keytool.exe" })
    )
    foreach ($c in $candidates) { if ($c -and (Test-Path $c)) { return $c } }
    $onPath = Get-Command keytool.exe -ErrorAction SilentlyContinue
    if ($onPath) { return $onPath.Source }
    return $null
}

function Read-Password([string]$prompt) {
    $secure = Read-Host -AsSecureString $prompt
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}

# The certificate's SHA-256 in a keystore, or $null when it can't be opened with $pass.
function Get-CertSha256([string]$store, [string]$pass) {
    $env:SYLPH_KS_PASS = $pass
    try { $out = (& $keytool -list -v -keystore $store -storepass:env SYLPH_KS_PASS) | Out-String }
    finally { Remove-Item Env:SYLPH_KS_PASS -ErrorAction SilentlyContinue }
    if ($LASTEXITCODE -eq 0 -and $out -match "SHA256:\s*([0-9A-F:]{95})") { return $Matches[1] }
    return $null
}

# A value for a .properties file: backslashes, leading spaces and non-ASCII escaped.
function ConvertTo-PropertyValue([string]$value) {
    $sb = New-Object System.Text.StringBuilder
    for ($i = 0; $i -lt $value.Length; $i++) {
        $c = $value[$i]
        if ($c -eq [char]'\') { [void]$sb.Append('\\') }
        elseif ($c -eq [char]' ' -and $i -eq 0) { [void]$sb.Append('\ ') }
        elseif ([int]$c -lt 0x20 -or [int]$c -gt 0x7E) { [void]$sb.Append(('\u{0:x4}' -f [int]$c)) }
        else { [void]$sb.Append($c) }
    }
    return $sb.ToString()
}

$keytool = Find-Keytool
if (-not $keytool) { Stop-Setup "keytool was not found. Install Android Studio or set JAVA_HOME to a JDK." }

if (Test-Path $Keystore) {
    Write-Host "Using the release keystore $Keystore"
    $pass = Read-Password "Keystore password"
} else {
    $debug = Join-Path $env:USERPROFILE ".android\debug.keystore"
    if (-not (Test-Path $debug)) {
        Stop-Setup "No keystore at $Keystore and no debug key to copy. Restore sylph-release.jks from your backup to that path."
    }
    if ((Get-CertSha256 $debug "android") -ne $Expected) {
        Stop-Setup "The debug key on this PC is not the key Sylph was published with. Restore sylph-release.jks from your backup to $Keystore instead."
    }
    Write-Host "Copying the key that signed Sylph 0.1 - 0.2 into $Keystore"
    Write-Host "Choose a password for it (at least 6 characters). You will need it on any PC that builds releases."
    $pass = Read-Password "New keystore password"
    if ($pass.Length -lt 6) { Stop-Setup "Use at least 6 characters." }
    if ((Read-Password "Type it again") -cne $pass) { Stop-Setup "The passwords don't match. Nothing was changed." }

    New-Item -ItemType Directory -Force -Path (Split-Path $Keystore) | Out-Null
    $env:SYLPH_KS_PASS = $pass
    try {
        & $keytool -importkeystore -noprompt `
            -srckeystore $debug -srcstoretype PKCS12 -srcstorepass android -srcalias androiddebugkey `
            -destkeystore $Keystore -deststoretype PKCS12 -destalias $Alias -deststorepass:env SYLPH_KS_PASS | Out-Null
    } finally { Remove-Item Env:SYLPH_KS_PASS -ErrorAction SilentlyContinue }
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $Keystore)) { Stop-Setup "keytool could not copy the key. Nothing else was changed." }
}

if ((Get-CertSha256 $Keystore $pass) -ne $Expected) {
    Stop-Setup "Wrong password, or this keystore doesn't hold Sylph's release key. keystore.properties was not written."
}

$props = Join-Path $repo "keystore.properties"
$value = ConvertTo-PropertyValue $pass
@(
    "# Sylph release signing (scripts\setup-release-signing.ps1). Git-ignored: never commit it.",
    "storeFile=$($Keystore -replace '\\', '/')",
    "storePassword=$value",
    "keyAlias=$Alias",
    "keyPassword=$value"
) | Set-Content -Encoding Ascii -Path $props

Write-Host ""
Write-Host "Done. Release builds are now signed with $Keystore" -ForegroundColor Green
Write-Host "Back up that file and its password (a password manager or a USB drive)."
Write-Host "Without them no later version of Sylph can update the app on a phone."
