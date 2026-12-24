#ifndef _IBVBUFFERCACHE_H
#define _IBVBUFFERCACHE_H

#include "ibvx_priv.h"

/*
 * Cache of registered memory, by address. The address is not enough to know that a registration is still good: the owner of the memory can give it back
 * to the system and take it again at the same address, and the registration still points to the memory that was there before. The heap of Java does it
 * when it shrinks and grows. So the owner says when its memory may have moved (IBV_MemoryMayHaveMoved), which begins a new epoch, and what was registered
 * in an earlier one is not used again. An old registration is given back to the caller, to be released, as soon as no operation uses it.
 *
 * The entries are in a table by address, and in a list from the one that was used least recently to the last one, which is the order in which they leave if there is
 * no room for more.
 */
#define CACHE_ROWS_BITS	10
typedef struct tBuffer {
   IBV_Buffer buffer;
   uint32_t epoch;	/* When the registration began */
   uint32_t uses;	/* Operations under way that use it */
   uint8_t own;		/* Memory of the library, which does not move: it is never old */
   struct tBuffer *next;	/* The next one of its row of the table */
   struct tBuffer *older;
   struct tBuffer *newer;
} Buffer;

typedef struct tBufferCache {
	Buffer *rows[1 << CACHE_ROWS_BITS];
	Buffer *oldest;
	Buffer *newest;
	uint32_t tamano;
	uint64_t bytes;		/* Registered memory, without the one of the library */
} IBVBufferCache;

void CrearIBVBufferCache(IBVBufferCache *lista);
/* The current epoch: it has to be read before the memory is registered */
uint32_t IBVBufferCacheEpoch(void);
/* Adds a registration that one operation uses. Returns 0, or -1 if there is no memory. */
int InsertarIBVBufferCache(IBVBufferCache *lista,void *addr,uint32_t size,struct ibv_mr *mr,uint32_t epoch,uint8_t own);
/* The registration of at least size bytes at addr, with one more use, or NULL if there is none in this epoch */
struct ibv_mr* IBVBufferCacheAcquire(IBVBufferCache *lista,void *addr,uint32_t size);
/* An operation does not use mr any more. If it was the last one and the registration is old, it leaves the cache and is returned: the caller owns the MR. */
struct ibv_mr* IBVBufferCacheRelease(IBVBufferCache *lista,struct ibv_mr *mr);
/* Takes out an old registration that no operation uses and returns it (NULL if there is none): the caller owns the MR */
struct ibv_mr* IBVBufferCacheTakeOld(IBVBufferCache *lista);
/* The same with the registration that was used least recently, old or not, to make room. The memory of the library stays. */
struct ibv_mr* IBVBufferCacheTakeIdle(IBVBufferCache *lista);
/* The same with any registration, when there are no more operations, until the cache is empty */
struct ibv_mr* IBVBufferCacheTakeAny(IBVBufferCache *lista);
struct ibv_mr* RemoveIBVBufferCache(IBVBufferCache *lista,void *addr);
int IBVBufferCacheVacia(IBVBufferCache *lista);

#endif /* _IBVBUFFERCACHE_H */
