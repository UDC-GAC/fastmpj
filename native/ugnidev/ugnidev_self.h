
#ifndef _Included_ugnidev_self_h
#define _Included_ugnidev_self_h

#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include "ugnidev_req.h"
#include "ugnidev_req_list.h"
#include "ugnidev_priv.h"
#include "ugnidev_util.h"
#include "ugnidev_debug.h"


ugnidev_error_t self_send(struct ugnidev_req *send_req);
ugnidev_error_t self_recv(struct ugnidev_req *recv_req);

#endif
