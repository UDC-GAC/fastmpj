#include "xxdev_mxmdev_req.h"

extern int rank;

int InsertNewSendRequest(mxmdev_send_req_list *list)
{
        mxmdev_send_req_t *new = NULL;

        if((new=(mxmdev_send_req_t*)malloc(sizeof(mxmdev_send_req_t)))==NULL)
        {
                perror("InsertNewSendRequest: Error in malloc");
                return -1;
        }

        new->next = NULL;

        if(EmptySendRequestList(list))
                list->first = new;
        else
                list->last->next = new;

        list->last = new;

        #ifdef DEBUG_REQ
        fprintf(stderr,"Rank %d->InsertNewSendRequest: inserted 0x%x\n",rank,new);
        #endif

        return 0;
}

int InsertNewRecvRequest(mxmdev_recv_req_list *list)
{
        mxmdev_recv_req_t *new = NULL;

        if((new=(mxmdev_recv_req_t*)malloc(sizeof(mxmdev_recv_req_t)))==NULL)
        {
                perror("InsertNewRecvRequest: Error in malloc");
                return -1;
        }

        new->next = NULL;

        if(EmptyRecvRequestList(list))
                list->first = new;
        else
                list->last->next = new;

        list->last = new;

        #ifdef DEBUG_REQ
        fprintf(stderr,"Rank %d->InsertNewRecvRequest: inserted 0x%x\n",rank,new);
        #endif

        return 0;
}

int CreateSendRequestList(mxmdev_send_req_list *list, uint32_t size)
{
	int i;

	if(size<=0)
	{
		fprintf(stderr,"Rank %d->CreateSendRequestList: size is %u\n",rank,size);
		return -1;
	}

	list->first = NULL;
        list->last  = NULL;

	for (i=0;i<size;i++)
	{
		if(InsertNewSendRequest(list) != 0)
			return -1;
	}

	return 0;
}

int CreateRecvRequestList(mxmdev_recv_req_list *list, uint32_t size)
{
	int i;

	if(size<=0)
	{
		fprintf(stderr,"Rank %d->CreateRecvRequestList: size is %u\n",rank,size);
		return -1;
	}

	list->first = NULL;
        list->last  = NULL;

	for (i=0;i<size;i++)
	{
		if(InsertNewRecvRequest(list) != 0)
			return -1;
	}

	return 0;
}

void PutSendRequestEntry(mxmdev_send_req_list *list, mxmdev_send_req_t *entry)
{
	entry->next = NULL;

	if(EmptySendRequestList(list))
		list->first = entry;
	else
		list->last->next = entry;

	list->last = entry;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->PutSendRequestEntry: reinserted 0x%x\n",rank,entry);
	#endif
}

void PutRecvRequestEntry(mxmdev_recv_req_list *list, mxmdev_recv_req_t *entry)
{
	entry->next = NULL;

	if(EmptyRecvRequestList(list))
		list->first = entry;
	else
		list->last->next = entry;

	list->last = entry;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->PutRecvRequestEntry: reinserted 0x%x\n",rank,entry);
	#endif
}

mxmdev_send_req_t* GetSendRequestEntry(mxmdev_send_req_list *list)
{
	mxmdev_send_req_t* out = NULL;

	if(EmptySendRequestList(list))
        {
		if(InsertNewSendRequest(list) != 0)
			return NULL;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %d->GetSendRequestEntry: inserted new entry\n",rank);
		#endif
	}

	out = list->first;
	list->first = list->first->next;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->GetSendRequestEntry: returned 0x%x\n",rank,out);
	#endif

	return out;
}

mxmdev_recv_req_t* GetRecvRequestEntry(mxmdev_recv_req_list *list)
{
	mxmdev_recv_req_t* out = NULL;

	if(EmptyRecvRequestList(list))
        {
		if(InsertNewRecvRequest(list) != 0)
			return NULL;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %d->GetRecvRequestEntry: inserted new entry\n",rank);
		#endif
	}

	out = list->first;
	list->first = list->first->next;

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->GetRecvRequestEntry: returned 0x%x\n",rank,out);
	#endif

	return out;
}

int EmptySendRequestList(mxmdev_send_req_list *list)
{
	return (list->first == NULL);
}

int EmptyRecvRequestList(mxmdev_recv_req_list *list)
{
	return (list->first == NULL);
}

void FreeSendRequestList(mxmdev_send_req_list *list)
{
	mxmdev_send_req_t *current;
	int count = 0;

        if(EmptySendRequestList(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %d->FreeSendRequestList: freed 0x%x\n",rank,current);
		#endif

                free(current);
		count++;
                current = list->first;
        }

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->FreeSendRequestList: freed %u entries (size %u)\n",rank,count,MXMDEV_SEND_REQUEST_LIST);
	#endif

	list->first = NULL;
        list->last  = NULL;

	return;
}

void FreeRecvRequestList(mxmdev_recv_req_list *list)
{
	mxmdev_recv_req_t *current;
	int count = 0;

        if(EmptyRecvRequestList(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;

		#ifdef DEBUG_REQ
		fprintf(stderr,"Rank %d->FreeRecvRequestList: freed 0x%x\n",rank,current);
		#endif

                free(current);
		count++;
                current = list->first;
        }

	#ifdef DEBUG_REQ
	fprintf(stderr,"Rank %d->FreeRecvRequestList: freed %u entries (size %u)\n",rank,count,MXMDEV_RECV_REQUEST_LIST);
	#endif

	list->first = NULL;
        list->last  = NULL;

	return;
}
