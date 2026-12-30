#!/system/bin/sh
# 回滚：su -c /data/local/tmp/rollback_core.sh
TARGET=/system/framework/core.jar
ORIG=/data/local/tmp/core_orig.jar

if [ ! -f $ORIG ]; then echo "ERR: $ORIG 不存在，先 push core_原版备份.jar"; exit 1; fi
md5sum $ORIG

mount -o remount,rw /system
cp -f $ORIG $TARGET
chmod 644 $TARGET
chown root:root $TARGET
sync
mount -o remount,ro /system
rm -f /data/dalvik-cache/*core.jar*
sync
echo ROLLBACK_OK
