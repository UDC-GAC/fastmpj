#ifndef _IBVBUFFERCACHE_H
#define _IBVBUFFERCACHE_H

#include "ibvx_priv.h"

typedef struct tBuffer {
   IBV_Buffer buffer;
   struct tBuffer *siguiente;
} Buffer;

typedef struct tBufferCache {
	Buffer *primero;
	Buffer *ultimo;
	uint32_t tamano;
} IBVBufferCache;

void CrearIBVBufferCache(IBVBufferCache *lista);
IBV_Buffer* InsertarIBVBufferCache(IBVBufferCache *lista,void *addr,uint32_t size,struct ibv_mr *mr);
struct ibv_mr* IBVBufferRegistrado(IBVBufferCache *lista,void *addr,uint32_t size);
struct ibv_mr* RemoveIBVBufferCache(IBVBufferCache *lista,void *addr);
int IBVBufferCacheVacia(IBVBufferCache *lista);
int BorrarIBVBufferCache(IBVBufferCache *lista);

#endif /* _IBVBUFFERCACHE_H */
