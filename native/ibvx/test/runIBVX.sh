#!/bin/sh
#set -x

if [ $# -lt 2 ]; then
       echo "Usage: $0 MACHINE_FILE APP [APP_ARGS]"
       exit -1
fi

HOSTFILE=$1
APP=$2

if [ ! -f $HOSTFILE ]; then
        echo "$HOSTFILE: file not found";
        exit 127;
fi

if [ ! -s $HOSTFILE ]; then
        echo "$HOSTFILE: file is empty";
        exit 127;
fi

if [ ! -r $HOSTFILE ]; then
        echo "$HOSTFILE: file is not readable";
        exit 127;
fi


NPROCS=`cat $HOSTFILE  | egrep -v "#" | wc -l`
lines=`cat $HOSTFILE  | egrep -v "#"`
DIR=`pwd`
RANK=0

shift 2

for i in `echo $lines`; do
	HOST=`echo $i | cut -d ":" -f 1`

	#echo "ssh $HOST 'cd $DIR;$APP $RANK $NPROCS $HOSTFILE $@' &"
	ssh $HOST "cd $DIR;$APP $RANK $NPROCS $HOSTFILE $@" &

	RANK=`expr $RANK + 1`
done

