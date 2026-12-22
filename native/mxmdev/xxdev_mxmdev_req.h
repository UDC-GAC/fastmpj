#include <stdlib.h>
#include <stdio.h>
#include "xxdev_mxmdev_const.h"

typedef struct mxmdev_send_req
{
	mxm_send_req_t  send_request;	
	struct mxmdev_send_req *next;
} mxmdev_send_req_t;

typedef struct
{
        mxmdev_send_req_t *first;
        mxmdev_send_req_t *last;
} mxmdev_send_req_list;

typedef struct mxmdev_recv_req
{
	mxm_recv_req_t  recv_request;	
	struct mxmdev_recv_req *next;
} mxmdev_recv_req_t;

typedef struct
{
        mxmdev_recv_req_t *first;
        mxmdev_recv_req_t *last;
} mxmdev_recv_req_list;

int CreateSendRequestList(mxmdev_send_req_list *list, uint32_t size);
mxmdev_send_req_t* GetSendRequestEntry(mxmdev_send_req_list *list);
void PutSendRequestEntry(mxmdev_send_req_list *list, mxmdev_send_req_t *entry);
int EmptySendRequestList(mxmdev_send_req_list *list);
void FreeSendRequestList(mxmdev_send_req_list *list);
int CreateRecvRequestList(mxmdev_recv_req_list *list, uint32_t size);
mxmdev_recv_req_t* GetRecvRequestEntry(mxmdev_recv_req_list *list);
void PutRecvRequestEntry(mxmdev_recv_req_list *list, mxmdev_recv_req_t *entry);
int EmptyRecvRequestList(mxmdev_recv_req_list *list);
void FreeRecvRequestList(mxmdev_recv_req_list *list);

/* Defined in es_udc_gac_fastmpj_xxdev_mxmdev_MXMDevice.c (declared with an empty list of parameters on purpose: it is also the progress callback of MXM) */
void mxmdev_wait(mxm_req_base_t *req);
void mxmdev_make_progress();
