#!/system/bin/sh
# 把 /data/local/tmp/ca_new 下的根证书装进系统证书库（已存在则跳过）
DEST=/system/etc/security/cacerts
SRC=/data/local/tmp/ca_new

mount -o remount,rw /system
if [ ! -d $DEST ]; then echo "ERR: no cacerts dir"; mount -o remount,ro /system; exit 1; fi

for f in $SRC/*; do
  n=${f##*/}
  if [ -f $DEST/$n ]; then
    echo "SKIP  $n (已存在)"
  else
    cp -f $f $DEST/$n
    chmod 644 $DEST/$n
    chown root:root $DEST/$n
    echo "ADDED $n"
  fi
done

sync
mount -o remount,ro /system
echo "---- 当前证书总数 ----"
ls $DEST | wc -l
echo CA_OK
