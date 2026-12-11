# 用法（手機需裝 debug 版，release 版無法 run-as）：
#   .\tools\dump-nfc-backup.ps1                 只列出內容
#   .\tools\dump-nfc-backup.ps1 -OutDir <資料夾>  另存每份備份的原始 NDEF bytes
param([string]$OutDir)
if ($OutDir) { New-Item -ItemType Directory -Force -Path $OutDir | Out-Null }
# 讀 App 的 SharedPreferences（debug 版才能 run-as），把每個備份解成 NDEF Text record
$xml = [xml]((adb shell run-as com.example.sunionnfctool cat shared_prefs/NdefStorage.xml) -join "`n")
foreach ($node in $xml.map.string) {
    $bytes = [Convert]::FromBase64String(($node.'#text' -replace '\s', ''))
    "== $($node.name)  ($($bytes.Length) bytes)"
    if ($OutDir) { [IO.File]::WriteAllBytes((Join-Path $OutDir "$($node.name).ndef"), $bytes) }
    $i = 0; $n = 0
    while ($i -lt $bytes.Length) {
        $flags = $bytes[$i]; $sr = ($flags -band 0x10) -ne 0; $il = ($flags -band 0x08) -ne 0; $tnf = $flags -band 0x07
        $typeLen = $bytes[$i + 1]; $i += 2
        if ($sr) { $payLen = $bytes[$i]; $i += 1 } else { $payLen = [BitConverter]::ToUInt32([byte[]]($bytes[($i + 3)..$i]), 0); $i += 4 }
        $idLen = 0; if ($il) { $idLen = $bytes[$i]; $i += 1 }
        $type = [Text.Encoding]::ASCII.GetString($bytes, $i, $typeLen); $i += $typeLen + $idLen
        $payload = [byte[]]$bytes[$i..($i + $payLen - 1)]; $i += $payLen
        if ($tnf -eq 1 -and $type -eq 'T') {
            $langLen = $payload[0] -band 0x3F
            $enc = if ($payload[0] -band 0x80) { [Text.Encoding]::BigEndianUnicode } else { [Text.Encoding]::UTF8 }
            $lang = [Text.Encoding]::ASCII.GetString($payload, 1, $langLen)
            "  record$n [Text lang=$lang] " + $enc.GetString($payload, 1 + $langLen, $payload.Length - 1 - $langLen)
        } else { "  record$n [tnf=$tnf type=$type] $payLen bytes" }
        $n++
        if ($flags -band 0x40) { break }   # ME：最後一筆
    }
}
