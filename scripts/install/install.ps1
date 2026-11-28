$previousErrorActionPreference = $ErrorActionPreference
$previousProgressPreference = $ProgressPreference
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$repo = 'Rickebo/mc-technical-modpack'
$releaseApi = "https://api.github.com/repos/$repo/releases/latest"
$maxDownload = 1GB
$maxEntries = 10000

function Get-BytesFromUrl([string] $Url, [string] $Destination, [long] $Limit) {
    $headers = @{ 'User-Agent' = $repo; 'Accept' = 'application/vnd.github+json' }
    $token = if ($env:GH_TOKEN) { $env:GH_TOKEN } else { $env:GITHUB_TOKEN }
    if ($token -and ([uri]$Url).Host -eq 'api.github.com') { $headers.Authorization = "Bearer $token" }
    Invoke-WebRequest -Uri $Url -OutFile $Destination -Headers $headers -UseBasicParsing
    if ((Get-Item -LiteralPath $Destination).Length -gt $Limit) { throw "Download exceeds the $Limit byte safety limit." }
}

function Get-Hash([byte[]] $Bytes) {
    $sha = [System.Security.Cryptography.SHA512]::Create()
    try { return ([BitConverter]::ToString($sha.ComputeHash($Bytes))).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
}

function Get-Sha1([byte[]] $Bytes) {
    $sha = [System.Security.Cryptography.SHA1]::Create()
    try { return ([BitConverter]::ToString($sha.ComputeHash($Bytes))).Replace('-', '').ToLowerInvariant() }
    finally { $sha.Dispose() }
}

function Read-ZipEntry([System.IO.Compression.ZipArchive] $Archive, [string] $Name) {
    $entry = $Archive.GetEntry($Name)
    if (-not $entry) { throw "The modpack is missing $Name." }
    $entryStream = $entry.Open()
    $memory = New-Object System.IO.MemoryStream
    try { $entryStream.CopyTo($memory); return ,$memory.ToArray() }
    finally { $entryStream.Dispose(); $memory.Dispose() }
}

function Convert-BytesToJson([byte[]] $Bytes, [string] $Description) {
    try { return ([System.Text.Encoding]::UTF8.GetString($Bytes) | ConvertFrom-Json) }
    catch { throw "$Description is not valid JSON." }
}

function Get-JarMetadata([byte[]] $Bytes, [string] $Filename) {
    $memory = [System.IO.MemoryStream]::new($Bytes)
    try {
        $jar = [System.IO.Compression.ZipArchive]::new($memory, [System.IO.Compression.ZipArchiveMode]::Read, $false)
        try { $meta = Convert-BytesToJson (Read-ZipEntry $jar 'fabric.mod.json') "fabric.mod.json in $Filename" }
        finally { $jar.Dispose() }
    }
    catch { throw "Invalid Fabric jar in the pack: $Filename." }
    if ($meta.id -notmatch '^[a-z0-9_.-]+$' -or -not $meta.version) { throw "Invalid Fabric mod metadata in $Filename." }
    return $meta
}

function Get-ReleaseAssets([string] $Temp) {
    $apiUrl = if ($env:MC_PACK_RELEASE_API_URL) { $env:MC_PACK_RELEASE_API_URL } else { $releaseApi }
    $apiFile = Join-Path $Temp 'release.json'
    Get-BytesFromUrl $apiUrl $apiFile 5000000
    $release = Get-Content -Raw -Encoding UTF8 -LiteralPath $apiFile | ConvertFrom-Json
    if ($release.tag_name -notlike 'pack/*') { throw 'The latest GitHub release is not a modpack release.' }
    $assets = @($release.assets)
    $pack = $assets | Where-Object { $_.name -match '\.zip$' -and $_.name -notmatch '\.zip\.sha512$' } | Select-Object -First 1
    if (-not $pack) { throw 'The latest pack release is missing its zip asset.' }
    $sidecar = $assets | Where-Object { $_.name -eq ($pack.name + '.sha512') } | Select-Object -First 1
    if (-not $sidecar) { throw 'The latest pack release is missing its SHA-512 asset.' }
    return @($pack.browser_download_url, $sidecar.browser_download_url, $pack.name)
}

function Get-ValidatedPack([string] $Temp) {
    $packUrl = $env:MC_PACK_URL
    $sidecarUrl = $env:MC_PACK_CHECKSUM_URL
    $assetName = ''
    if (-not $packUrl -or -not $sidecarUrl) {
        $assets = Get-ReleaseAssets $Temp
        $packUrl, $sidecarUrl, $assetName = $assets
    }
    if (-not $assetName) { $assetName = [System.IO.Path]::GetFileName(([uri]$packUrl).AbsolutePath) }
    $zipPath = Join-Path $Temp 'pack.zip'
    $sidecarPath = Join-Path $Temp 'pack.sha512'
    Get-BytesFromUrl $packUrl $zipPath $maxDownload
    Get-BytesFromUrl $sidecarUrl $sidecarPath 4096
    $sidecarText = (Get-Content -Raw -Encoding UTF8 -LiteralPath $sidecarPath).Trim()
    if ($sidecarText -notmatch '^([0-9a-fA-F]{128})\s+(\S+)$') { throw 'The SHA-512 sidecar has an invalid format.' }
    if ($Matches[2] -ne $assetName) { throw 'The SHA-512 sidecar names a different archive.' }
    if ((Get-Hash ([System.IO.File]::ReadAllBytes($zipPath))) -ne $Matches[1].ToLowerInvariant()) { throw 'The modpack SHA-512 does not match its release sidecar.' }

    Add-Type -AssemblyName System.IO.Compression
    $stream = [System.IO.File]::OpenRead($zipPath)
    $zip = [System.IO.Compression.ZipArchive]::new($stream, [System.IO.Compression.ZipArchiveMode]::Read, $false)
    try {
        $entries = @($zip.Entries)
        if ($entries.Count -gt $maxEntries) { throw 'The modpack contains too many files.' }
        $names = @{}
        $files = @{}
        [long]$total = 0
        foreach ($entry in $entries) {
            $name = $entry.FullName.TrimEnd('/')
            if (-not $name) { continue }
            if ($name.Contains('\') -or $name.StartsWith('/') -or $name -match '^[A-Za-z]:' -or @($name.Split('/')) -contains '..' -or @($name.Split('/')) -contains '.') {
                throw "Unsafe path in modpack archive: $name"
            }
            $folded = $name.ToLowerInvariant()
            if ($names.ContainsKey($folded)) { throw "Duplicate path in modpack archive: $name" }
            $names[$folded] = $true
            $mode = ($entry.ExternalAttributes -shr 16) -band 0xF000
            if ($mode -eq 0xA000) { throw "Symlinks are not allowed in modpack archives: $name" }
            if (-not $entry.FullName.EndsWith('/')) {
                $total += $entry.Length
                if ($total -gt $maxDownload) { throw 'The unpacked modpack exceeds the 1 GiB safety limit.' }
                $files[$name] = Read-ZipEntry $zip $entry.FullName
            }
        }
    }
    finally { $zip.Dispose(); $stream.Dispose() }

    if (-not $files.ContainsKey('pack-manifest.json')) { throw 'The modpack is missing pack-manifest.json.' }
    $manifest = Convert-BytesToJson $files['pack-manifest.json'] 'pack-manifest.json'
    foreach ($key in @('minecraft', 'fabric_loader', 'pack_version')) {
        if (-not $manifest.$key -or $manifest.$key -notmatch '^[A-Za-z0-9.+_-]+$') { throw "The modpack manifest has an invalid $key." }
    }
    $expected = @{}
    foreach ($mod in @($manifest.mods)) {
        $filename = [string]$mod.filename
        if (-not $filename -or [IO.Path]::GetFileName($filename) -ne $filename -or $filename.Contains('\') -or -not $filename.EndsWith('.jar')) { throw 'The modpack manifest has an invalid jar filename.' }
        $expected["mods/$filename"] = [string]$mod.sha512
    }
    foreach ($mod in @($manifest.custom_mods)) {
        foreach ($property in @($mod.sha512.PSObject.Properties)) {
            $filename = [string]$property.Name
            if (-not $filename -or [IO.Path]::GetFileName($filename) -ne $filename -or $filename.Contains('\') -or -not $filename.EndsWith('.jar')) { throw 'The modpack manifest has an invalid jar filename.' }
            $expected["mods/$filename"] = [string]$property.Value
        }
    }
    $actual = @($files.Keys | Where-Object { $_ -match '^mods/[^/]+\.jar$' })
    if ($expected.Count -eq 0 -or $actual.Count -ne $expected.Count) { throw 'The modpack jar list does not match pack-manifest.json.' }
    $allModPaths = @($files.Keys | Where-Object { $_ -like 'mods/*' })
    if ($allModPaths.Count -ne $expected.Count) { throw 'The modpack contains an unexpected path under mods/.' }
    $ids = @{}
    $modFiles = @{}
    foreach ($path in $expected.Keys) {
        if (-not $files.ContainsKey($path)) { throw "The modpack is missing $path." }
        $expectedHash = $expected[$path]
        if ($expectedHash -notmatch '^[0-9a-fA-F]{128}$' -or (Get-Hash $files[$path]) -ne $expectedHash.ToLowerInvariant()) { throw "The manifest SHA-512 does not match $path." }
        $filename = [IO.Path]::GetFileName($path)
        $meta = Get-JarMetadata $files[$path] $filename
        if ($ids.ContainsKey($meta.id)) { throw "The modpack has more than one top-level jar for mod id $($meta.id)." }
        $ids[$meta.id] = $true
        $modFiles[$filename] = $files[$path]
    }
    $overrides = @{}
    foreach ($path in $files.Keys) { if ($path -notmatch '^mods/' -and $path -notin @('pack-manifest.json', 'INSTALL.txt')) { $overrides[$path] = $files[$path] } }
    return @($manifest, $modFiles, $overrides)
}

function Get-MinecraftRoot {
    if ($env:MC_PACK_MINECRAFT_ROOT) { return [IO.Path]::GetFullPath($env:MC_PACK_MINECRAFT_ROOT) }
    if (-not $env:APPDATA) { throw 'APPDATA is not set. Run this from Windows PowerShell.' }
    return Join-Path $env:APPDATA '.minecraft'
}

function Select-LauncherProfilesFile($Root) {
    $available = @(@('launcher_profiles.json', 'launcher_profiles_microsoft_store.json') | Where-Object { Test-Path -LiteralPath (Join-Path $Root $_) -PathType Leaf })
    if ($available.Count -eq 0) { throw "Could not find launcher_profiles.json or launcher_profiles_microsoft_store.json in $Root. Open the Minecraft Launcher once, then run this installer again." }
    if ($env:MC_PACK_LAUNCHER_PROFILES_FILE) {
        if ($available -notcontains $env:MC_PACK_LAUNCHER_PROFILES_FILE) { throw 'The requested Minecraft Launcher profile file was not found.' }
        return (Join-Path $Root $env:MC_PACK_LAUNCHER_PROFILES_FILE)
    }
    if ($available.Count -eq 1) { return (Join-Path $Root $available[0]) }
    Write-Host 'Choose the Minecraft Launcher profile file:'
    for ($i = 0; $i -lt $available.Count; $i++) { Write-Host ("  {0}. {1}" -f ($i + 1), $available[$i]) }
    $selection = 0
    while ($true) {
        $answer = Read-Host 'Select a launcher profile file'
        if ([int]::TryParse($answer, [ref]$selection) -and $selection -ge 1 -and $selection -le $available.Count) { return (Join-Path $Root $available[$selection - 1]) }
    }
}

function Select-Profile($Root, $Manifest) {
    $profileFile = Select-LauncherProfilesFile $Root
    $profilesData = Get-Content -Raw -Encoding UTF8 -LiteralPath $profileFile | ConvertFrom-Json
    if ($null -eq $profilesData.profiles) { $profilesData | Add-Member -NotePropertyName profiles -NotePropertyValue ([pscustomobject]@{}) }
    $versionId = "fabric-loader-$($Manifest.fabric_loader)-$($Manifest.minecraft)"
    $profiles = @()
    foreach ($property in @($profilesData.profiles.PSObject.Properties)) {
        if ($property.Value.lastVersionId -eq $versionId) {
            $gameDir = if ($property.Value.gameDir) { [Environment]::ExpandEnvironmentVariables([string]$property.Value.gameDir) } else { $Root }
            if (-not [IO.Path]::IsPathRooted($gameDir)) { $gameDir = Join-Path $Root $gameDir }
            $profiles += [pscustomobject]@{ Id = $property.Name; Name = [string]$property.Value.name; GameDir = [IO.Path]::GetFullPath($gameDir) }
        }
    }
    for ($i = 0; $i -lt $profiles.Count; $i++) { Write-Host ("  {0}. {1} ({2})" -f ($i + 1), $profiles[$i].Name, $profiles[$i].GameDir) }
    $createOption = $profiles.Count + 1
    Write-Host ("  {0}. Create a new Minecraft Launcher profile" -f $createOption)
    if ($env:MC_PACK_INSTALL_SELECTION -eq 'new') { $selection = $createOption }
    elseif ($env:MC_PACK_INSTALL_SELECTION) { $selection = [int]$env:MC_PACK_INSTALL_SELECTION }
    else {
        $selection = 0
        while ($true) {
            $answer = Read-Host 'Choose a profile'
            if ([int]::TryParse($answer, [ref]$selection) -and $selection -ge 1 -and $selection -le $createOption) { break }
        }
    }
    if ($selection -lt 1 -or $selection -gt $createOption) { throw 'The selected Minecraft Launcher profile does not exist.' }
    if ($selection -le $profiles.Count) { return @($Root, $profiles[$selection - 1], $profilesData, $versionId, $profileFile, $false) }
    $base = Join-Path $Root 'mc-technical-modpack'
    $gameDir = $base
    $suffix = 2
    while (Test-Path -LiteralPath $gameDir) { $gameDir = "$base-$suffix"; $suffix++ }
    $newProfile = [pscustomobject]@{ Id = [guid]::NewGuid().ToString(); Name = 'MC Technical Modpack'; GameDir = $gameDir }
    return @($Root, $newProfile, $profilesData, $versionId, $profileFile, $true)
}

function Write-AtomicJson($Path, $Object) {
    $temp = "$Path.tmp-$([guid]::NewGuid().ToString('N'))"
    $backup = "$Path.backup-$([guid]::NewGuid().ToString('N'))"
    $encoding = New-Object System.Text.UTF8Encoding -ArgumentList $false
    try {
        [IO.File]::WriteAllText($temp, (($Object | ConvertTo-Json -Depth 100) + "`n"), $encoding)
        if (Test-Path -LiteralPath $Path) { [IO.File]::Replace($temp, $Path, $backup) }
        else { [IO.File]::Move($temp, $Path) }
    }
    finally {
        if (Test-Path -LiteralPath $temp) { Remove-Item -LiteralPath $temp -Force }
        if (Test-Path -LiteralPath $backup) { Remove-Item -LiteralPath $backup -Force }
    }
}

function Install-Mods($ModFiles, $Overrides, [string] $GameDir) {
    [void][IO.Directory]::CreateDirectory($GameDir)
    $modsDir = Join-Path $GameDir 'mods'
    if (Test-Path -LiteralPath $modsDir) {
        if ((Get-Item -Force -LiteralPath $modsDir).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Refusing to install through a reparse point: $modsDir" }
        $links = Get-ChildItem -Force -Recurse -LiteralPath $modsDir | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint } | Select-Object -First 1
        if ($links) { throw "Refusing to copy a mods directory containing a reparse point: $($links.FullName)" }
    }
    $managed = @{}
    foreach ($filename in $ModFiles.Keys) { $managed[(Get-JarMetadata $ModFiles[$filename] $filename).id] = $true }
    $stage = Join-Path $GameDir ".mc-technical-modpack-mods-$([guid]::NewGuid().ToString('N'))"
    $backup = Join-Path $GameDir ".mc-technical-modpack-backup-$([guid]::NewGuid().ToString('N'))"
    try {
        if (Test-Path -LiteralPath $modsDir) { Copy-Item -Force -Recurse -LiteralPath $modsDir -Destination $stage }
        else { [void][IO.Directory]::CreateDirectory($stage) }
        foreach ($item in @(Get-ChildItem -File -Force -LiteralPath $stage)) {
            if ($item.Extension -ne '.jar') { continue }
            try {
                $oldBytes = [IO.File]::ReadAllBytes($item.FullName)
                $id = (Get-JarMetadata $oldBytes $item.Name).id
                if ($managed.ContainsKey($id)) { Remove-Item -LiteralPath $item.FullName -Force }
            }
            catch { }
        }
        foreach ($filename in $ModFiles.Keys) {
            $destination = Join-Path $stage $filename
            if (Test-Path -LiteralPath $destination) { throw "Pack jar filename conflicts with an unrelated file: $filename" }
            [IO.File]::WriteAllBytes($destination, $ModFiles[$filename])
        }
        if (Test-Path -LiteralPath $modsDir) { Move-Item -LiteralPath $modsDir -Destination $backup }
        try { Move-Item -LiteralPath $stage -Destination $modsDir }
        catch { if ((Test-Path -LiteralPath $backup) -and -not (Test-Path -LiteralPath $modsDir)) { Move-Item -LiteralPath $backup -Destination $modsDir }; throw }
        if (Test-Path -LiteralPath $backup) { Remove-Item -LiteralPath $backup -Recurse -Force }
    }
    finally {
        if (Test-Path -LiteralPath $stage) { Remove-Item -LiteralPath $stage -Recurse -Force }
        if ((Test-Path -LiteralPath $backup) -and (Test-Path -LiteralPath $modsDir)) { Remove-Item -LiteralPath $backup -Recurse -Force }
    }
    foreach ($path in $Overrides.Keys) {
        $target = [IO.Path]::GetFullPath((Join-Path $GameDir ($path.Replace('/', [IO.Path]::DirectorySeparatorChar))))
        if (-not $target.StartsWith(([IO.Path]::GetFullPath($GameDir).TrimEnd('\') + '\'), [StringComparison]::OrdinalIgnoreCase)) { throw "Unsafe override path: $path" }
        if (Test-Path -LiteralPath $target) { continue }
        $parent = [IO.Path]::GetDirectoryName($target)
        $cursor = $parent
        while ($cursor -and $cursor.StartsWith($GameDir, [StringComparison]::OrdinalIgnoreCase)) {
            if ((Test-Path -LiteralPath $cursor -PathType Container) -and ((Get-Item -Force -LiteralPath $cursor).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Refusing to write through a reparse point: $cursor" }
            $cursor = [IO.Path]::GetDirectoryName($cursor)
        }
        [void][IO.Directory]::CreateDirectory($parent)
        [IO.File]::WriteAllBytes($target, $Overrides[$path])
    }
}

$tempRoot = Join-Path ([IO.Path]::GetTempPath()) "mc-pack-install-$([guid]::NewGuid().ToString('N'))"
try {
    [void][IO.Directory]::CreateDirectory($tempRoot)
    $pack = Get-ValidatedPack $tempRoot
    $manifest, $modFiles, $overrides = $pack
    $root = Get-MinecraftRoot
    $selection = Select-Profile $root $manifest
    $root, $profile, $profilesData, $versionId, $profileFile, $isNew = $selection
    if (-not $env:MC_PACK_INSTALL_TEST -and (Get-Process -Name 'MinecraftLauncher' -ErrorAction SilentlyContinue)) {
        throw 'Close Minecraft Launcher before installing so it cannot overwrite its profile file, then run this command again.'
    }
    $manifestUrl = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json'
    $manifestFile = Join-Path $tempRoot 'minecraft-versions.json'
    Get-BytesFromUrl $manifestUrl $manifestFile 5000000
    $versionManifest = Get-Content -Raw -Encoding UTF8 -LiteralPath $manifestFile | ConvertFrom-Json
    $gameVersion = @($versionManifest.versions | Where-Object { $_.id -eq $manifest.minecraft } | Select-Object -First 1)
    if ($gameVersion.Count -ne 1) { throw "Minecraft $($manifest.minecraft) is not present in the official version manifest." }
    $gameFile = Join-Path $tempRoot 'minecraft-version.json'
    $gameUrl = [string]$gameVersion[0].url
    Get-BytesFromUrl $gameUrl $gameFile 5000000
    $gameBytes = [IO.File]::ReadAllBytes($gameFile)
    if ((Get-Sha1 $gameBytes) -ne $gameVersion[0].sha1.ToLowerInvariant()) { throw 'The Minecraft version metadata SHA-1 does not match the official version manifest.' }
    $gameMetadata = Convert-BytesToJson $gameBytes 'Minecraft version metadata'
    if ($gameMetadata.id -ne $manifest.minecraft) { throw 'Mojang returned version metadata for a different Minecraft version.' }
    $loaderUrl = "https://meta.fabricmc.net/v2/versions/loader/$($manifest.minecraft)/$($manifest.fabric_loader)/profile/json"
    $loaderFile = Join-Path $tempRoot 'fabric-loader.json'
    Get-BytesFromUrl $loaderUrl $loaderFile 5000000
    $loader = Get-Content -Raw -Encoding UTF8 -LiteralPath $loaderFile | ConvertFrom-Json
    if ($loader.id -ne $versionId -or $loader.inheritsFrom -ne $manifest.minecraft) { throw 'Fabric Meta returned a loader profile for a different game or loader version.' }
    $gameVersionDir = Join-Path (Join-Path $root 'versions') $manifest.minecraft
    [void][IO.Directory]::CreateDirectory($gameVersionDir)
    [IO.File]::WriteAllBytes((Join-Path $gameVersionDir "$($manifest.minecraft).json"), $gameBytes)
    $versionDir = Join-Path (Join-Path $root 'versions') $versionId
    [void][IO.Directory]::CreateDirectory($versionDir)
    Write-AtomicJson (Join-Path $versionDir "$versionId.json") $loader
    if ($isNew) {
        $newProfile = [ordered]@{
            name = $profile.Name
            type = 'custom'
            created = [DateTime]::UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'")
            lastUsed = [DateTime]::UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'")
            lastVersionId = $versionId
            gameDir = $profile.GameDir
        }
        $profilesData.profiles | Add-Member -NotePropertyName $profile.Id -NotePropertyValue $newProfile -Force
    }
    Install-Mods $modFiles $overrides $profile.GameDir
    if ($isNew) { Write-AtomicJson $profileFile $profilesData }
    Write-Host "Installed $($modFiles.Count) mods to $($profile.Name) ($($profile.GameDir))."
    if ($isNew) { Write-Host 'The new profile is ready in the Minecraft Launcher.' }
}
catch {
    $installFailure = "Install failed: $($_.Exception.Message)"
}
finally {
    if (Test-Path -LiteralPath $tempRoot) { Remove-Item -LiteralPath $tempRoot -Recurse -Force }
    $ErrorActionPreference = $previousErrorActionPreference
    $ProgressPreference = $previousProgressPreference
}
if ($installFailure) { throw $installFailure }
