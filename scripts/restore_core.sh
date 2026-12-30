#!/system/bin/sh
# 从 core.jar.bak 恢复原版（开机 logo 卡死时的抢修脚本）
mount -o remount,rw /system
if [ ! -f /system/framework/core.jar.bak ]; then
  echo "ERR: no bak"
  exit 1
fi
cp -f /system/framework/core.jar.bak /system/framework/core.jar
chmod 644 /system/framework/core.jar
chown root:root /system/framework/core.jar
sync
mount -o remount,ro /system
rm -f /data/dalvik-cache/*core.jar*
sync
echo RESTORE_OK
