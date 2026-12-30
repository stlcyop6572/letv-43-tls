#!/system/bin/sh
# 在电视上以 root 运行：su -c /data/local/tmp/flash_core.sh
TARGET=/system/framework/core.jar
NEW=/data/local/tmp/core_new.jar
BAK=/system/framework/core.jar.bak

echo "== 补丁前 =="
md5sum $TARGET
if [ ! -f $NEW ]; then echo "ERR: $NEW 不存在"; exit 1; fi
echo "== 新包 =="
md5sum $NEW

mount -o remount,rw /system
echo "== 备份 =="
if [ ! -f $BAK ]; then
  cp -f $TARGET $BAK
  echo "已创建 $BAK"
else
  echo "$BAK 已存在，保留首次备份"
fi

echo "== 覆盖 =="
cp -f $NEW $TARGET
chmod 644 $TARGET
chown root:root $TARGET
sync

echo "== 复核 =="
md5sum $TARGET

mount -o remount,ro /system
rm -f /data/dalvik-cache/*core.jar*
sync
echo FLASH_OK
