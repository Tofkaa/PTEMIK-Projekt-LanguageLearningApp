#requires -Version 7.3
# Windows DPAPI binds each backup to this Windows profile. Keep a separate offline recovery copy.
[CmdletBinding()]
param([string]$Restore)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Security
$scope = [Security.Cryptography.DataProtectionScope]::CurrentUser
$directory = Join-Path $env:LOCALAPPDATA 'LanguageApp\PrivateBackups'
$source = Join-Path (Split-Path -Parent $PSScriptRoot) '.env.release'

if ($Restore) {
    # Never overwrite the current configuration or write a temporary plaintext file.
    $item = Get-Item -LiteralPath $Restore
    if ($item.DirectoryName -ne $directory -or $item.Extension -ne '.dpapi') {
        throw 'Choose a backup from the local LanguageApp PrivateBackups folder.'
    }
    $content = [Security.Cryptography.ProtectedData]::Unprotect(
        [IO.File]::ReadAllBytes($item.FullName), $null, $scope)
    $private = [Security.AccessControl.FileSecurity]::new()
    $private.SetAccessRuleProtection($true, $false)
    $private.AddAccessRule([Security.AccessControl.FileSystemAccessRule]::new(
        [Security.Principal.WindowsIdentity]::GetCurrent().User, 'FullControl', 'Allow'))
    $stream = [IO.FileSystemAclExtensions]::Create(
        [IO.FileInfo]::new($source), 'CreateNew', 'Write', 'None', 4096, 'None', $private)
    try {
        $stream.Write($content, 0, $content.Length)
    } finally {
        $stream.Dispose()
    }
    Write-Output 'Restored .env.release'
    return
}

$content = [IO.File]::ReadAllBytes($source)
if (!$content.Length) { throw 'Empty release configuration.' }
$ciphertext = [Security.Cryptography.ProtectedData]::Protect($content, $null, $scope)
[void][IO.Directory]::CreateDirectory($directory)
$destination = Join-Path $directory ("release-{0:yyyyMMdd-HHmmss-fff}.dpapi" -f (Get-Date))
$stream = [IO.File]::Open($destination, 'CreateNew', 'Write', 'None')
try {
    $stream.Write($ciphertext, 0, $ciphertext.Length)
} finally {
    $stream.Dispose()
}
$verified = [Security.Cryptography.ProtectedData]::Unprotect(
    [IO.File]::ReadAllBytes($destination), $null, $scope)
if (![Linq.Enumerable]::SequenceEqual[byte]($content, $verified)) { throw 'Backup verification failed.' }
Write-Output $destination
