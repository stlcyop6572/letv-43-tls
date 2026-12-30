param([string[]]$Hosts, [string]$Dev = 'YOUR_TV_IP:5555')

$ErrorActionPreference = 'Stop'
$adb = 'adb'
$dev = $Dev
$dir = $PSScriptRoot

& $adb connect $dev | Out-Null
Start-Sleep -Seconds 1
& $adb devices

Write-Host "== 推送探针 ==" -ForegroundColor Cyan
& $adb push "$dir\gcmprobe.jar" /data/local/tmp/gcmprobe.jar
& $adb shell "mkdir -p /data/local/tmp/dd"

Write-Host ""
$argStr = ''
if ($Hosts) { $argStr = ' ' + ($Hosts -join ' ') }
if ($Hosts) {
    Write-Host "== 跑探针：指定目标 $($Hosts -join ' ') ==" -ForegroundColor Cyan
} else {
    Write-Host "== 跑探针：默认测 www.cloudflare.com / api.github.com / www.baidu.com / www.qq.com ==" -ForegroundColor Cyan
}
& $adb shell "ANDROID_DATA=/data/local/tmp/dd dalvikvm -cp /data/local/tmp/gcmprobe.jar GcmProbe$argStr"

Write-Host ""
Write-Host "判定标准：" -ForegroundColor Green
Write-Host "  GCM 套件数 = 8        -> 补丁生效（刷前是 0）"
Write-Host "  supported 含 TLSv1.2  -> 协议表生效（刷前只有 TLSv1/SSLv3）"
Write-Host "  A 段 OK               -> 该站整条链路通"
Write-Host "  A 段失败 / B 段 OK    -> 套件没问题，卡在证书链；看 B 段打印的 chain root 是哪个根"
Write-Host "  A、B 都失败且报套件   -> 补丁未生效，或服务端只收 AEAD"
Write-Host ""
Write-Host "只想测某几个站：.\验证.ps1 -Hosts www.baidu.com,www.qq.com -Dev 192.168.1.50:5555" -ForegroundColor DarkGray
