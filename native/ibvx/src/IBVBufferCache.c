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

void CrearIBVBufferCache(IBVBufferCache *lista)
{
	lista->primero=NULL;
	lista->ultimo=NULL;
	lista->tamano=0;
}

int IBVBufferCacheVacia(IBVBufferCache *lista)
{
	return (lista->tamano==0);
}

int InsertarIBVBufferCache(IBVBufferCache *lista,void *addr,uint32_t size,struct ibv_mr *mr,uint32_t epoch,uint8_t own)
{
	Buffer *nuevo;

	if((nuevo=(Buffer*)malloc(sizeof(Buffer)))==NULL)
		return -1;

	nuevo->buffer.addr=addr;
	nuevo->buffer.size=size;
	nuevo->buffer.mr=mr;
	nuevo->epoch=epoch;
	nuevo->uses=1;
	nuevo->own=own;
	nuevo->siguiente=NULL;

	if(IBVBufferCacheVacia(lista))
		lista->primero=nuevo;
	else
		lista->ultimo->siguiente=nuevo;

	lista->ultimo=nuevo;
	lista->tamano++;

	return 0;
}

struct ibv_mr* IBVBufferCacheAcquire(IBVBufferCache *lista,void *addr,uint32_t size)
{
	Buffer *actual;

	for(actual=lista->primero; actual!=NULL; actual=actual->siguiente)
	{
		if(actual->buffer.addr == addr && actual->buffer.size >= size && !isOld(actual))
		{
			actual->uses++;
			return actual->buffer.mr;
		}
	}

	return NULL;
}

/* Takes out the entry after anterior (the first one if it is NULL) and returns its MR */
static struct ibv_mr* takeOut(IBVBufferCache *lista,Buffer *anterior)
{
	Buffer *actual = anterior == NULL ? lista->primero : anterior->siguiente;
	struct ibv_mr *mr = actual->buffer.mr;

	if(anterior == NULL)
		lista->primero=actual->siguiente;
	else
		anterior->siguiente=actual->siguiente;

	if(lista->ultimo == actual)
		lista->ultimo=anterior;

	lista->tamano--;
	free(actual);
	return mr;
}

struct ibv_mr* IBVBufferCacheRelease(IBVBufferCache *lista,struct ibv_mr *mr)
{
	Buffer *actual, *anterior = NULL;

	for(actual=lista->primero; actual!=NULL; anterior=actual, actual=actual->siguiente)
	{
		if(actual->buffer.mr == mr)
		{
			actual->uses--;
			return actual->uses == 0 && isOld(actual) ? takeOut(lista,anterior) : NULL;
		}
	}

	return NULL;
}

struct ibv_mr* IBVBufferCacheTakeOld(IBVBufferCache *lista)
{
	Buffer *actual, *anterior = NULL;

	for(actual=lista->primero; actual!=NULL; anterior=actual, actual=actual->siguiente)
	{
		if(actual->uses == 0 && isOld(actual))
			return takeOut(lista,anterior);
	}

	return NULL;
}

/* Takes out the entry that was registered for addr and returns its MR (NULL if there is none): the caller owns the MR */
struct ibv_mr* RemoveIBVBufferCache(IBVBufferCache *lista,void *addr)
{
	Buffer *actual, *anterior = NULL;

	for(actual=lista->primero; actual!=NULL; anterior=actual, actual=actual->siguiente)
	{
		if(actual->buffer.addr == addr)
			return takeOut(lista,anterior);
	}

	return NULL;
}

int BorrarIBVBufferCache(IBVBufferCache *lista)
{
	Buffer *actual;

	if(IBVBufferCacheVacia(lista))
		return 0;

	actual=lista->primero;

	while(lista->tamano>0)
	{
		lista->primero=actual->siguiente;
		free(actual);
		lista->tamano--;
		actual=lista->primero;
	}
	lista->ultimo=NULL;

	return 0;
}
