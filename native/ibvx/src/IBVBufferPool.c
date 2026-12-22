#include <IBVBufferPool.h>

int checkCQ(int num);
extern int16_t max_inline_data_value;

struct ibv_mr inline_buffer_mr;

/* The messages that arrive are numbered in the order that the library takes them from the completion queue, from all the sources */
static uint64_t llegadas = 0;

/* The buffers start in cache lines of their own, and the memory is aligned to the page that the registration pins */
#define POOL_BUFFER_ALIGN	64
#define POOL_REGION_ALIGN	4096

int CrearPoolBuffers(PoolBuffers *pool,uint32_t numBuffers,uint32_t sizeBuffer,uint16_t rank,ibv_pool_t type,struct ibv_pd *pd)
{
	int i;
	uint64_t id=0;
	size_t stride=((size_t)sizeBuffer+POOL_BUFFER_ALIGN-1) & ~((size_t)POOL_BUFFER_ALIGN-1);

	if((pool->buffers=(IBV_Buffer *)calloc(numBuffers,sizeof(IBV_Buffer)))==NULL)
	{
		perror("CrearPoolBuffers(): calloc");
		return -1;
	}

	pool->tamano = numBuffers;
	pool->tipo = type;
	pool->rank=rank;
	pool->primero=NULL;
	pool->ultimo=NULL;
	pool->numLibres=0;
	pool->numPosted=0;

	if((pool->libres=(uint32_t *)malloc(numBuffers*sizeof(uint32_t)))==NULL)
	{
		perror("CrearPoolBuffers(): malloc");
		return -1;
	}

	if(pool->tipo == POOL_SEND)
	{
		pool->inline_buffer.size = max_inline_data_value;
		pool->inline_buffer.pos = UINT32_MAX;
		pool->inline_buffer.id = UINT64_MAX;
		pool->inline_buffer.mr = &inline_buffer_mr;
		
		if(max_inline_data_value > 0)
		{
			if((pool->inline_buffer.addr=(void*)malloc(pool->inline_buffer.size))==NULL)
                	{
                        	perror("CrearPoolBuffers(): malloc");
	                        return -1;
			}
                }
	}

	/* One block of memory, registered once: the buffers share the registration (and its keys), which costs one pinning and one entry in the card instead of one for each */
	if(posix_memalign(&pool->region,POOL_REGION_ALIGN,stride*numBuffers) != 0)
	{
		perror("CrearPoolBuffers(): posix_memalign");
		return -1;
	}

	if((pool->regionMR=RegisterMR(pd,pool->region,stride*numBuffers))==NULL)
		return -1;

	for(i=0;i<numBuffers;i++)
	{
		pool->buffers[i].addr=(char*)pool->region+i*stride;
		pool->buffers[i].id=id++;
		pool->buffers[i].size=sizeBuffer;
		pool->buffers[i].pos=i;
		pool->buffers[i].status = FREE;
		pool->buffers[i].mr = pool->regionMR;
		pool->buffers[i].control = type == POOL_CONTROL;

		/* The stack gives the buffers in the order of their positions */
		pool->libres[numBuffers-1-i] = i;
		pool->numLibres++;

		#ifdef DEBUG5
		fprintf(stderr,"Rank %u->Buffer created id=%lu,size=%u bytes,pos=%u,status=%u,addr=0x%p\n",pool->rank,pool->buffers[i].id,pool->buffers[i].size,pool->buffers[i].pos,pool->buffers[i].status,pool->buffers[i].addr);
		#endif
	}
	return 0;
}

IBV_Buffer* ObtenerBufferLibre(PoolBuffers *pool)
{
	do
	{
		if(pool->numLibres > 0)
		{
			IBV_Buffer *buffer = &(pool->buffers[pool->libres[--pool->numLibres]]);

			buffer->status = POSTED;

			if(pool->tipo == POOL_RECV)
				pool->numPosted++;

			#ifdef DEBUG5
			if(pool->tipo == POOL_SEND)
				fprintf(stderr,"Rank %u->Free SEND buffer pos=%u with id=%lu\n",pool->rank,buffer->pos,buffer->id);
			else
				fprintf(stderr,"Rank %u->Free RECV buffer pos=%u with id=%lu\n",pool->rank,buffer->pos,buffer->id);
			#endif
			return buffer;
		}

		if(pool->tipo != POOL_RECV)
		{
			#ifdef DEBUG5
			fprintf(stderr,"Rank %u->No free buffers in send pool, flushing CQ...\n",pool->rank);
			#endif

			if(checkCQ(POLL_CQ_RATE_MAX) == -1)
				return NULL;
		}
	}while(pool->tipo != POOL_RECV);
	
	return NULL;
}

/* A COMPLETED buffer leaves the list of the messages that have arrived */
static void QuitarCompleted(PoolBuffers *pool,IBV_Buffer *buffer)
{
	if(buffer->prev != NULL)
		buffer->prev->next = buffer->next;
	else
		pool->primero = buffer->next;

	if(buffer->next != NULL)
		buffer->next->prev = buffer->prev;
	else
		pool->ultimo = buffer->prev;

	buffer->prev = NULL;
	buffer->next = NULL;
}

int DevolverBuffer(PoolBuffers *pool,uint32_t pos)
{
	if(pool->buffers[pos].status == COMPLETED)
		QuitarCompleted(pool,&pool->buffers[pos]);

	pool->buffers[pos].status = FREE;
	pool->libres[pool->numLibres++] = pos;

	#ifdef DEBUG5
	switch(pool->tipo)
	{
		case POOL_SEND:
		case POOL_CONTROL:
		{
			fprintf(stderr,"Rank %u->Returned to the pool SEND buffer pos=%u with id=%lu\n",pool->rank,pos,pool->buffers[pos].id);
		}break;
		case POOL_RECV:	
		{	
			uint16_t rankSrc = *((uint16_t*)(pool->buffers[pos].addr));
			fprintf(stderr,"Rank %u->Returned to the pool RECV buffer pos=%u with id=%lu for rankSrc %u\n",pool->rank,pos,pool->buffers[pos].id,rankSrc);
		}break;
		default:
		{
			fprintf(stderr,"Rank %u->DevolverBuffer(): Unknown buffer pool type: %u\n",pool->rank,pool->tipo);
			return -1;
		}
	}
	#endif

	return 0;
}

/* The oldest message from this source that matches the header (tag, which may be the wild card, and context) */
IBV_Buffer* BuscarBufferRecvCompleted(PoolBuffers *pool,IBV_Header header)
{
	IBV_Buffer *buffer;

	for(buffer=pool->primero;buffer!=NULL;buffer=buffer->next)
	{
		uint16_t tag = *((uint16_t*)(buffer->addr+(HEADER_FIELD_SIZE)));
		uint16_t context = *((uint16_t*)(buffer->addr+(2*HEADER_FIELD_SIZE)));

		/* The end of a rendezvous belongs to the receive that is waiting for it (BuscarBufferRecvEnd), it is not a message to be matched by tag */
		if((*((uint16_t*)(buffer->addr+(3*HEADER_FIELD_SIZE))) & IBVX_TYPE_MASK) == RNDZV_END)
			continue;

		if((header[1] == tag || header[1] == IBVX_ANY_TAG) && header[2] == context)
		{
			#ifdef DEBUG5
			fprintf(stderr,"Rank %u->Buffer RECV found! pos=%u completed with id=%lu arrival=%lu rankSrc=%u rankDst=%u tag=%u context=%u type %u\n",pool->rank,buffer->pos,buffer->id,buffer->arrival,header[0],pool->rank,header[1],header[2],header[3]);
			#endif

			return buffer;
		}
	}

	return NULL;
}

/* The end of the rendezvous of the receive with the given id */
IBV_Buffer* BuscarBufferRecvEnd(PoolBuffers *pool,uint32_t requestID)
{
	IBV_Buffer *buffer;

	for(buffer=pool->primero;buffer!=NULL;buffer=buffer->next)
	{
		if((*((uint16_t*)(buffer->addr+(3*HEADER_FIELD_SIZE))) & IBVX_TYPE_MASK) == RNDZV_END
			&& *((uint32_t*)(buffer->addr+HEADER_SIZE)) == requestID)
			return buffer;
	}

	return NULL;
}

int MarcarBufferRecvCompleted(PoolBuffers *pool,uint32_t pos,uint32_t bytes)
{
	if(pool->buffers[pos].status == POSTED)
	{
		IBV_Buffer *buffer = &pool->buffers[pos];

		buffer->status = COMPLETED;
		pool->numPosted--;
		buffer->bytes = bytes;
		buffer->arrival = llegadas++;
		buffer->prev = pool->ultimo;
		buffer->next = NULL;

		if(pool->ultimo != NULL)
			pool->ultimo->next = buffer;
		else
			pool->primero = buffer;

		pool->ultimo = buffer;

		#ifdef DEBUG5
 		uint16_t *rankSrc=(uint16_t*)(pool->buffers[pos].addr);
		uint16_t *tag=(uint16_t*)(pool->buffers[pos].addr+(HEADER_FIELD_SIZE));
		uint16_t *context=(uint16_t*)(pool->buffers[pos].addr+(2*HEADER_FIELD_SIZE));
		uint16_t *type=(uint16_t*)(pool->buffers[pos].addr+(3*HEADER_FIELD_SIZE));
		fprintf(stderr,"Rank %u->Marked RECV buffer pos=%u as complete with id=%lu arrival=%lu bytes=%u rankSrc %u rankDst %u tag %u context %u type %u\n",pool->rank,pos,pool->buffers[pos].id,pool->buffers[pos].arrival,(bytes-HEADER_SIZE),*rankSrc,pool->rank,*tag,*context,*type);
		#endif
		return 0;
	}

	fprintf(stderr,"Rank %u->MarcarBufferRecvCompleted(): Wrong state (%u) of RECV Buffer pos=%u\n",pool->rank,pool->buffers[pos].status,pos);
	
	return -1;
}

int LiberarPoolBuffers(PoolBuffers *pool)
{
	/* Messages that were copied out of the pool and nobody received */
	while(pool->primero != NULL)
	{
		IBV_Buffer *buffer = pool->primero;

		pool->primero = buffer->next;

		if(buffer->pos == UINT32_MAX)
		{
			free(buffer->addr);
			free(buffer);
		}
	}

	if(DeregisterMR(pool->regionMR) == -1)
		return -1;

	free(pool->region);
	free(pool->buffers);
	free(pool->libres);

	return 0;
}
