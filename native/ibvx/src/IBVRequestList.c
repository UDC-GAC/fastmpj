#include "IBVRequestList.h"

extern uint16_t rank;
IBVRequestList availableRequestList;

static inline void printRequest(IBV_Request *request)
{
        fprintf(stderr,"Rank %u->printRequest: %p, id %u, type %d, completed %d, protocol %d, bytes %u, peer_rank %u, header[0] %u, header[1] %u, header[2] %u, header[3] %u\n", rank, request, request->id, request->type, request->completed, request->protocol, request->bytes, request->peer_rank, request->header[0], request->header[1], request->header[2], request->header[3]);
}

int EmptyIBVRequestList(IBVRequestList *list)
{
	return (list->first == NULL);
}

static inline int InsertNewAvailableRequest()
{
        IBV_Request *new = NULL;

        if((new=(IBV_Request *)malloc(sizeof(IBV_Request)))==NULL)
        {
                perror("InsertNewAvailableRequest: Error in malloc");
                return -1;
        }

        new->next = NULL;

        if(EmptyIBVRequestList(&availableRequestList))
                availableRequestList.first = new;
        else
                availableRequestList.last->next = new;

        availableRequestList.last = new;

        #ifdef DEBUG_REQ
        fprintf(stderr,"Rank %u->InsertNewAvailableRequest: inserted 0x%x\n",rank,new);
        #endif

        return 0;
}

static inline int CreateAvailableIBVRequestList()
{
	int i;

	availableRequestList.first=NULL;
	availableRequestList.last=NULL;
	availableRequestList.requestID=0;

	for (i=0;i<IBVX_REQ_LIST_SIZE;i++)
	{
		if(InsertNewAvailableRequest() != 0)
			return -1;
	}

	return 0;
}

static inline void FreeAvailableIBVRequestList()
{
	IBV_Request *current;
	int count = 0;

        if(EmptyIBVRequestList(&availableRequestList))
                return;

        current = availableRequestList.first;

        while(current != NULL)
        {
                availableRequestList.first = current->next;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %u->FreeAvailableIBVRequestList: freed 0x%x\n",rank,current);
		#endif

                free(current);
		count++;
                current = availableRequestList.first;
        }

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %u->FreeAvailableIBVRequestList: freed %u entries\n",rank,count);
	#endif

	availableRequestList.first = NULL;
        availableRequestList.last  = NULL;
	availableRequestList.requestID=0;

	return;
}

static inline IBV_Request* GetAvailableIBVRequest()
{
	IBV_Request *out = NULL;

	if(EmptyIBVRequestList(&availableRequestList))
        {
		if(InsertNewAvailableRequest() != 0)
			return NULL;
	}

	out = availableRequestList.first;
	availableRequestList.first = availableRequestList.first->next;

	if (out->next == NULL)
		availableRequestList.last = NULL;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %u->GetAvailableIBVRequest: returned 0x%x\n",rank,out);
	#endif

	return out;
}

static inline void PutAvailableIBVRequest(IBV_Request *entry)
{
	entry->next = NULL;

	if(EmptyIBVRequestList(&availableRequestList))
		availableRequestList.first = entry;
	else
		availableRequestList.last->next = entry;

	availableRequestList.last = entry;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %u->PutAvailableIBVRequest: reinserted 0x%x\n",rank,entry);
	#endif
}

int CreateIBVRequestList(IBVRequestList *list)
{
	list->first=NULL;
	list->last=NULL;
	list->requestID=0;

	if(EmptyIBVRequestList(&availableRequestList))
	{
		if(CreateAvailableIBVRequestList() != 0)
			return -1;
	}

	return 0;
}

ibv_request_t InsertIBVRequest(IBVRequestList *list)
{
	IBV_Request *new = NULL;

	if((new = GetAvailableIBVRequest()) == NULL)
		return NULL;

	new->id = list->requestID++;
	new->next = NULL;

	if(EmptyIBVRequestList(list))
		list->first = new;
	else
		list->last->next = new;

	list->last = new;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %u->InsertIBVRequest: inserted 0x%x\n",rank,new);
	#endif

	return new;
}

int RemoveIBVRequest(IBVRequestList *list, ibv_request_t request)
{
	IBV_Request *req = request;
	IBV_Request *actual,*anterior;

	if(EmptyIBVRequestList(list))
	{
		fprintf(stderr,"Rank %u->RemoveIBVRequest: list is empty!\n",rank);
		return -1;
	}

	actual = list->first;
	anterior = NULL;

	while(actual != NULL)
	{
		if(actual == req)
		{
			if(actual == list->first)
				list->first = actual->next;
			if(actual == list->last)
				list->last = anterior;
			if(anterior != NULL)
				anterior->next = actual->next;

			// Return it to the list of available ones
			PutAvailableIBVRequest(actual);

			#ifdef DEBUG_REQ
			if(req->type == REQUEST_SEND || req->type == REQUEST_SEND_RDMA_WRITE)
				fprintf(stderr,"Rank %u->RemoveIBVRequest: removed 0x%x (SEND)\n",rank,req);
			else if(req->type == REQUEST_RECV)
				fprintf(stderr,"Rank %u->RemoveIBVRequest: removed 0x%x (RECV)\n",rank,req);
			else
				fprintf(stderr,"Rank %u->RemoveIBVRequest: removed 0x%x (UNKNOWN!)\n",rank,req);
			#endif
			return 0;
		}
		anterior = actual;
		actual = actual->next;
	}

	fprintf(stderr,"Rank %u->RemoveIBVRequest: request %p not found!\n",rank,req);
	return -1;
}

void FreeIBVRequestList(IBVRequestList *list)
{
	IBV_Request *current;
	int count = 0;

	FreeAvailableIBVRequestList();

        if(EmptyIBVRequestList(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %u->FreeIBVRequestList: freed 0x%x\n",rank,current);
		#endif

                free(current);
		count++;
                current = list->first;
        }

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %u->FreeIBVRequestList: freed %u entries\n",rank,count);
	#endif

	list->first = NULL;
        list->last  = NULL;

	return;
}

IBV_Request* BuscarIBVRequestByID(IBVRequestList *list,uint32_t requestID)
{
	IBV_Request *actual;

	if(EmptyIBVRequestList(list))
		return NULL;

	actual=list->first;

	while(actual!=NULL)
	{
		if(actual->id==requestID)
			return actual;

		actual=actual->next;
	}
	return NULL;
}

IBV_Request* BuscarIBVRequest(IBVRequestList *list,IBV_Header header)
{
	IBV_Request *actual;

	if(EmptyIBVRequestList(list))
		return NULL;

	actual=list->first;

	while(actual!=NULL)
	{
		if(!actual->completed)
		{
			if((actual->header[0] == header[0] || actual->header[0] == IBVX_ANY_RANK) && (actual->header[1] == header[1] || actual->header[1] == IBVX_ANY_TAG) && actual->header[2] == header[2] && actual->header[3] == header[3])
					return actual;
		}
		actual=actual->next;
	}
	return NULL;
}

