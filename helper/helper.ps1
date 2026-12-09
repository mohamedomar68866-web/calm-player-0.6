# Calm Player download helper
# Runs yt-dlp on this PC (home internet) and hands the file to the Calm Player app.
# Only answers the Calm Player site, only YouTube links, only on this computer.

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$Port = 47123
$Allowed = @(
  'https://mohamedomar68866-web.github.io',
  'http://localhost:8765'
)
if ($env:CALM_EXTRA_ORIGIN) { $Allowed += $env:CALM_EXTRA_ORIGIN }

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Bin  = Join-Path $Root 'bin'
$Work = Join-Path $Root 'work'
New-Item -ItemType Directory -Force -Path $Bin, $Work | Out-Null
try { [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12 } catch {}

$IsWin = ($env:OS -eq 'Windows_NT')
$Exe = if ($IsWin) { '.exe' } else { '' }
$YtDlp = if ($env:CALM_YTDLP) { $env:CALM_YTDLP } else { Join-Path $Bin "yt-dlp$Exe" }
$env:PATH = "$Bin$([IO.Path]::PathSeparator)$env:PATH"


function Get-Zip($url, $want) {
  $zip = Join-Path $env:TEMP ("calm-" + [guid]::NewGuid().ToString() + '.zip')
  $dir = $zip + '.d'
  Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $zip
  Expand-Archive -Path $zip -DestinationPath $dir -Force
  foreach ($w in $want) {
    $f = Get-ChildItem -Path $dir -Recurse -Filter $w | Select-Object -First 1
    if ($f) { Copy-Item $f.FullName (Join-Path $Bin $w) -Force }
  }
  Remove-Item $zip -Force; Remove-Item $dir -Recurse -Force
}

if (-not $env:CALM_YTDLP) {
  if (-not (Test-Path $YtDlp)) {
    Write-Host 'First run: downloading yt-dlp...'
    Invoke-WebRequest -UseBasicParsing -Uri 'https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe' -OutFile $YtDlp
  } else {
    Write-Host 'Updating yt-dlp...'
    try { & $YtDlp -U | Out-Null } catch {}
  }
  if (-not (Test-Path (Join-Path $Bin 'deno.exe'))) {
    Write-Host 'First run: downloading Deno (needed by yt-dlp for YouTube)...'
    Get-Zip 'https://github.com/denoland/deno/releases/latest/download/deno-x86_64-pc-windows-msvc.zip' @('deno.exe')
  }
  if (-not (Test-Path (Join-Path $Bin 'ffmpeg.exe'))) {
    Write-Host 'First run: downloading ffmpeg (for MP3 and 720p)... this one is big, please wait.'
    Get-Zip 'https://github.com/yt-dlp/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip' @('ffmpeg.exe', 'ffprobe.exe')
  }
}

# leftovers from an earlier run
Get-ChildItem -Path $Work -File -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue

function Send-Json($ctx, $code, $obj) {
  $b = [Text.Encoding]::UTF8.GetBytes(($obj | ConvertTo-Json -Compress -Depth 5))
  $ctx.Response.StatusCode = $code
  $ctx.Response.ContentType = 'application/json; charset=utf-8'
  $ctx.Response.ContentLength64 = $b.Length
  $ctx.Response.OutputStream.Write($b, 0, $b.Length)
  $ctx.Response.Close()
}

function Get-VideoId($url) {
  if (-not $url) { return $null }
  $u = $null
  if (-not [Uri]::TryCreate([string]$url, [UriKind]::Absolute, [ref]$u)) { return $null }
  $h = $u.Host.ToLower() -replace '^(www\.|m\.|music\.)', ''
  if ($h -eq 'youtu.be') { $m = [regex]::Match($u.AbsolutePath, '^/([\w-]{11})') }
  elseif ($h -eq 'youtube.com') {
    $m = [regex]::Match($u.Query, '[?&]v=([\w-]{11})')
    if (-not $m.Success) { $m = [regex]::Match($u.AbsolutePath, '^/(?:shorts|embed|live)/([\w-]{11})') }
  } else { return $null }
  if ($m.Success) { return $m.Groups[1].Value } else { return $null }
}

$listener = New-Object Net.HttpListener
$listener.Prefixes.Add("http://localhost:$Port/")
try { $listener.Start() } catch {
  Write-Host "Could not start on port $Port. Is the helper already running in another window?"
  if ($IsWin) { Read-Host 'Press Enter to close' }
  exit 1
}
Write-Host ''
Write-Host "Calm Player download helper is running on http://localhost:$Port"
Write-Host 'Keep this window open while you download. Close it when you are done.'
Write-Host ''

while ($listener.IsListening) {
  $ctx = $listener.GetContext()
  $req = $ctx.Request; $res = $ctx.Response
  try {
    $origin = $req.Headers['Origin']
    if ($origin -and ($Allowed -notcontains $origin)) { Send-Json $ctx 403 @{ status = 'error'; error = @{ code = 'error.helper.origin' } }; continue }
    if ($origin) {
      $res.AddHeader('Access-Control-Allow-Origin', $origin)
      $res.AddHeader('Vary', 'Origin')
    }
    $path = $req.Url.AbsolutePath

    if ($req.HttpMethod -eq 'OPTIONS') {
      $res.AddHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
      $res.AddHeader('Access-Control-Allow-Headers', 'Content-Type, Accept, Authorization')
      $res.AddHeader('Access-Control-Allow-Private-Network', 'true')
      $res.StatusCode = 204; $res.Close(); continue
    }

    if ($req.HttpMethod -eq 'GET' -and $path -eq '/') {
      Send-Json $ctx 200 @{ ok = $true; name = 'calm-helper'; version = 1 }; continue
    }

    if ($req.HttpMethod -eq 'POST' -and $path -eq '/') {
      if (-not $origin) { Send-Json $ctx 403 @{ status = 'error'; error = @{ code = 'error.helper.origin' } }; continue }
      $body = (New-Object IO.StreamReader($req.InputStream, [Text.Encoding]::UTF8)).ReadToEnd() | ConvertFrom-Json
      $vid = Get-VideoId $body.url
      if (-not $vid) { Send-Json $ctx 400 @{ status = 'error'; error = @{ code = 'error.helper.link' } }; continue }
      $audio = ($body.downloadMode -eq 'audio')
      $tag = if ($audio) { 'a' } else { 'v' }
      Get-ChildItem -Path $Work -Filter "$vid-$tag.*" -ErrorAction SilentlyContinue | Remove-Item -Force -ErrorAction SilentlyContinue
      $out = Join-Path $Work "$vid-$tag.%(ext)s"
      $ya = @('--no-playlist', '--no-part', '--no-mtime', '--newline', '--ffmpeg-location', $Bin,
        '--match-filter', 'availability!=subscriber_only & availability!=premium_only & availability!=needs_auth',
        '-o', $out)
      if ($audio) { $ya += @('-f', 'bestaudio/best', '-x', '--audio-format', 'mp3', '--audio-quality', '0') }
      else { $ya += @('-f', 'bv*[height<=720][ext=mp4]+ba[ext=m4a]/b[height<=720][ext=mp4]/bv*[height<=720]+ba/b[height<=720]/b', '--merge-output-format', 'mp4') }
      $ya += "https://www.youtube.com/watch?v=$vid"
      Write-Host "Downloading $vid ($(if ($audio) {'mp3'} else {'mp4'}))..."
      $log = & $YtDlp @ya 2>&1 | ForEach-Object { "$_" }
      $file = Get-ChildItem -Path $Work -Filter "$vid-$tag.*" -ErrorAction SilentlyContinue | Where-Object { $_.Extension -in '.mp3', '.mp4', '.m4a', '.webm', '.mkv' } | Select-Object -First 1
      if (-not $file) {
        $text = ($log | Select-Object -Last 3) -join ' '
        $code = 'error.helper.ytdlp'
        if ($text -match 'not a bot|Sign in to confirm') { $code = 'error.helper.bot' }
        elseif ($text -match 'members|subscriber|premium|does not pass filter') { $code = 'error.helper.members' }
        elseif ($text -match 'Private video|unavailable') { $code = 'error.helper.unavailable' }
        Write-Host "Failed: $text"
        Send-Json $ctx 200 @{ status = 'error'; error = @{ code = $code; text = $text } }; continue
      }
      Write-Host "Ready: $($file.Name)"
      Send-Json $ctx 200 @{ status = 'tunnel'; url = "http://localhost:$Port/file/$($file.Name)"; filename = $file.Name }; continue
    }

    if ($req.HttpMethod -eq 'GET' -and $path -match '^/file/([\w-]{11}-[av]\.(mp3|mp4|m4a|webm|mkv))$') {
      $name = $Matches[1]
      $full = Join-Path $Work $name
      if (-not (Test-Path $full)) { Send-Json $ctx 404 @{ status = 'error'; error = @{ code = 'error.helper.gone' } }; continue }
      $type = switch -regex ($name) { '\.mp3$' { 'audio/mpeg' } '\.m4a$' { 'audio/mp4' } '\.webm$' { 'video/webm' } '\.mkv$' { 'video/x-matroska' } default { 'video/mp4' } }
      $fs = [IO.File]::OpenRead($full)
      try {
        $res.StatusCode = 200; $res.ContentType = $type; $res.ContentLength64 = $fs.Length
        $res.AddHeader('Access-Control-Expose-Headers', 'Content-Length')
        $fs.CopyTo($res.OutputStream)
      } finally { $fs.Close(); try { $res.Close() } catch {} }
      Remove-Item $full -Force -ErrorAction SilentlyContinue
      continue
    }

    Send-Json $ctx 404 @{ status = 'error'; error = @{ code = 'error.helper.path' } }
  } catch {
    Write-Host "Error: $($_.Exception.Message)"
    try { Send-Json $ctx 500 @{ status = 'error'; error = @{ code = 'error.helper.internal' } } } catch {}
  }
}
