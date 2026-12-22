#ifndef _IBVREQUESTLIST_H
#define _IBVREQUESTLIST_H

#include "ibvx_priv.h"
#include "ibvx.h"
#include <string.h>

typedef struct tRequestList {
	IBV_Request *first;
	IBV_Request *last;
	uint32_t requestID;
} IBVRequestList;

int CreateIBVRequestList(IBVRequestList *list);
int EmptyIBVRequestList(IBVRequestList *list);
ibv_request_t InsertIBVRequest(IBVRequestList *list);
int RemoveIBVRequest(IBVRequestList *list, ibv_request_t request);
void FreeIBVRequestList(IBVRequestList *list);
IBV_Request* BuscarIBVRequestByID(IBVRequestList *list, uint32_t requestID);
IBV_Request* BuscarIBVRequest(IBVRequestList *list, IBV_Header header);


#endif /* _IBVREQUESTLIST_H */
