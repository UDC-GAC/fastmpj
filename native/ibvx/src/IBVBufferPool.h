#ifndef _IBVBUFFERPOOL_H
#define _IBVBUFFERPOOL_H

#include <stdio.h>
#include <stdlib.h>
#include "ibv.h"
#include "ibvx_priv.h"
#include "ibvx.h"

#define FREE 		200
#define POSTED 		201
#define COMPLETED 	202

typedef enum {
	POOL_SEND,     
	POOL_RECV,
	POOL_CONTROL,	/* small buffers for control messages: used as a send pool */
 	POOL_UNKNOWN,
} ibv_pool_t;

typedef struct 
{
	IBV_Buffer *buffers;	/* Buffers list */
	void *region;		/* The memory of all the buffers, one block */
	struct ibv_mr *regionMR;	/* registered once for all of them */
	uint32_t tamano;	/* Buffers list size */
	ibv_pool_t tipo;	/* POOL_SEND or POOL_RECV */
	uint16_t rank;		/* Process rank */
	uint32_t *libres;	/* Positions of the FREE buffers, used as a stack */
	uint32_t numLibres;	/* How many of them */
	uint32_t numPosted;	/* Reception pool: buffers that wait for a message in the queue pair */
	IBV_Buffer *primero;	/* Reception pool: the COMPLETED buffers, the oldest first */
	IBV_Buffer *ultimo;	/* and the newest */
	IBV_Buffer inline_buffer;
} PoolBuffers;

int CrearPoolBuffers(PoolBuffers *pool,uint32_t numBuffers,uint32_t sizeBuffer,uint16_t rank,ibv_pool_t type,struct ibv_pd *pd);
IBV_Buffer* ObtenerBufferLibre(PoolBuffers *pool);
IBV_Buffer* ObtenerInlineBuffer(PoolBuffers *pool);
int DevolverBuffer(PoolBuffers *pool,uint32_t pos);
IBV_Buffer* BuscarBufferRecvCompleted(PoolBuffers *pool,IBV_Header header);
IBV_Buffer* BuscarBufferRecvEnd(PoolBuffers *pool,uint32_t requestID);
int MarcarBufferRecvCompleted(PoolBuffers *pool,uint32_t pos,uint32_t bytes);
int LiberarPoolBuffers(PoolBuffers *pool);

#endif /* _IBVBUFFERPOOL_H */
