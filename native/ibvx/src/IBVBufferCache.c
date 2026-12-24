#include <string.h>
#include "IBVBufferCache.h"

/* Any thread can begin an epoch: the one of the virtual machine that collects the garbage does */
static uint32_t currentEpoch = 0;

void IBV_MemoryMayHaveMoved(void)
{
	__atomic_add_fetch(&currentEpoch,1,__ATOMIC_SEQ_CST);
}

uint32_t IBVBufferCacheEpoch(void)
{
	return __atomic_load_n(&currentEpoch,__ATOMIC_SEQ_CST);
}

static int isOld(const Buffer *entry)
{
	return !entry->own && entry->epoch != IBVBufferCacheEpoch();
}

/* The arrays of a program are often at the same distance from one another: the multiplication spreads them over the table */
static Buffer** rowOf(IBVBufferCache *lista,void *addr)
{
	return &lista->rows[((uint64_t)(uintptr_t)addr * 0x9E3779B97F4A7C15ull) >> (64 - CACHE_ROWS_BITS)];
}

static void appendAsNewest(IBVBufferCache *lista,Buffer *entry)
{
	entry->newer=NULL;
	entry->older=lista->newest;

	if(lista->newest == NULL)
		lista->oldest=entry;
	else
		lista->newest->newer=entry;

	lista->newest=entry;
}

static void unlinkFromAges(IBVBufferCache *lista,Buffer *entry)
{
	if(entry->older == NULL)
		lista->oldest=entry->newer;
	else
		entry->older->newer=entry->newer;

	if(entry->newer == NULL)
		lista->newest=entry->older;
	else
		entry->newer->older=entry->older;
}

/* Takes an entry out and returns its MR */
static struct ibv_mr* takeOut(IBVBufferCache *lista,Buffer *entry)
{
	struct ibv_mr *mr = entry->buffer.mr;
	Buffer **link = rowOf(lista,entry->buffer.addr);

	while(*link != entry)
		link=&(*link)->next;

	*link=entry->next;
	unlinkFromAges(lista,entry);
	lista->tamano--;

	if(!entry->own)
		lista->bytes-=entry->buffer.size;

	free(entry);
	return mr;
}

void CrearIBVBufferCache(IBVBufferCache *lista)
{
	memset(lista,0,sizeof(*lista));
}

int IBVBufferCacheVacia(IBVBufferCache *lista)
{
	return (lista->tamano==0);
}

int InsertarIBVBufferCache(IBVBufferCache *lista,void *addr,uint32_t size,struct ibv_mr *mr,uint32_t epoch,uint8_t own)
{
	Buffer **row = rowOf(lista,addr);
	Buffer *nuevo;

	if((nuevo=(Buffer*)malloc(sizeof(Buffer)))==NULL)
		return -1;

	nuevo->buffer.addr=addr;
	nuevo->buffer.size=size;
	nuevo->buffer.mr=mr;
	nuevo->epoch=epoch;
	nuevo->uses=1;
	nuevo->own=own;
	nuevo->next=*row;
	*row=nuevo;
	appendAsNewest(lista,nuevo);
	lista->tamano++;

	if(!own)
		lista->bytes+=size;

	return 0;
}

struct ibv_mr* IBVBufferCacheAcquire(IBVBufferCache *lista,void *addr,uint32_t size)
{
	Buffer *actual;

	for(actual=*rowOf(lista,addr); actual!=NULL; actual=actual->next)
	{
		if(actual->buffer.addr == addr && actual->buffer.size >= size && !isOld(actual))
		{
			actual->uses++;
			unlinkFromAges(lista,actual);
			appendAsNewest(lista,actual);
			return actual->buffer.mr;
		}
	}

	return NULL;
}

struct ibv_mr* IBVBufferCacheRelease(IBVBufferCache *lista,struct ibv_mr *mr)
{
	Buffer *actual;

	for(actual=*rowOf(lista,mr->addr); actual!=NULL; actual=actual->next)
	{
		if(actual->buffer.mr == mr)
		{
			actual->uses--;
			return actual->uses == 0 && isOld(actual) ? takeOut(lista,actual) : NULL;
		}
	}

	return NULL;
}

struct ibv_mr* IBVBufferCacheTakeOld(IBVBufferCache *lista)
{
	Buffer *actual;

	for(actual=lista->oldest; actual!=NULL; actual=actual->newer)
	{
		if(actual->uses == 0 && isOld(actual))
			return takeOut(lista,actual);
	}

	return NULL;
}

struct ibv_mr* IBVBufferCacheTakeIdle(IBVBufferCache *lista)
{
	Buffer *actual;

	for(actual=lista->oldest; actual!=NULL; actual=actual->newer)
	{
		if(actual->uses == 0 && !actual->own)
			return takeOut(lista,actual);
	}

	return NULL;
}

struct ibv_mr* IBVBufferCacheTakeAny(IBVBufferCache *lista)
{
	return lista->oldest == NULL ? NULL : takeOut(lista,lista->oldest);
}

/* Takes out the entry that was registered for addr and returns its MR (NULL if there is none): the caller owns the MR */
struct ibv_mr* RemoveIBVBufferCache(IBVBufferCache *lista,void *addr)
{
	Buffer *actual;

	for(actual=*rowOf(lista,addr); actual!=NULL; actual=actual->next)
	{
		if(actual->buffer.addr == addr)
			return takeOut(lista,actual);
	}

	return NULL;
}
