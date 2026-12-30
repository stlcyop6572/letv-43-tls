param([string]$Dev = 'YOUR_TV_IP:5555')

$ErrorActionPreference = 'Stop'
$adb = 'adb'
$dev = $Dev
$dir = $PSScriptRoot
# 刷入前先记录你机器上原版 core.jar 的 md5（adb shell md5sum /system/framework/core.jar），
# 填到这里作为基线；基线不符就拒绝刷入，避免不同固件互相覆盖。
$BASELINE = 'FILL_YOUR_ORIGINAL_CORE_MD5'

Write-Host "== 连接 ==" -ForegroundColor Cyan
& $adb connect $dev
Start-Sleep -Seconds 1
& $adb devices

Write-Host "== 校验现场 core.jar 是否为补丁基线版本 ==" -ForegroundColor Cyan
$md5 = (& $adb shell "md5sum /system/framework/core.jar") -join ' '
Write-Host $md5
if ($md5 -notmatch $BASELINE) {
    Write-Host "!! 现场 md5 与基线 $BASELINE 不一致：固件不是同一版，禁止刷入。" -ForegroundColor Red
    exit 1
}

Write-Host "== 推送 ==" -ForegroundColor Cyan
& $adb push "$dir\core.jar" /data/local/tmp/core_new.jar
& $adb push "$dir\flash_core.sh" /data/local/tmp/flash_core.sh

Write-Host "== 执行刷入脚本（root）==" -ForegroundColor Cyan
$r = & $adb shell "su -c /data/local/tmp/flash_core.sh"
$r

if (($r -join "`n") -match 'FLASH_OK') {
    Write-Host "== 刷入成功，3 秒后重启 ==" -ForegroundColor Green
    Start-Sleep -Seconds 3
    & $adb reboot
} else {
    Write-Host "!! 未得到 FLASH_OK，已中止，未重启。请把上面输出发我。" -ForegroundColor Yellow
}
