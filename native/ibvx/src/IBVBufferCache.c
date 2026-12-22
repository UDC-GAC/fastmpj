#include "IBVBufferCache.h"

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

IBV_Buffer* InsertarIBVBufferCache(IBVBufferCache *lista,void *addr,uint32_t size,struct ibv_mr *mr)
{
	Buffer *nuevo;

	if((nuevo=(Buffer*)malloc(sizeof(Buffer)))==NULL)
		return NULL;

	nuevo->buffer.addr=addr;
	nuevo->buffer.size=size;
	nuevo->buffer.mr=mr;
	nuevo->siguiente=NULL;

	if(IBVBufferCacheVacia(lista))
		lista->primero=nuevo;
	else
		lista->ultimo->siguiente=nuevo;

	lista->ultimo=nuevo;
	lista->tamano++;

	return &(nuevo->buffer);
}

struct ibv_mr* IBVBufferRegistrado(IBVBufferCache *lista,void *addr,uint32_t size)
{
	Buffer *actual;

	if(IBVBufferCacheVacia(lista))
		return NULL;
	
	actual=lista->primero;

	while(actual!=NULL)
	{
		if(actual->buffer.addr == addr && actual->buffer.size >= size)
			return actual->buffer.mr;

		actual=actual->siguiente;
	}

	return NULL;
}

/* Takes out the entry that was registered for addr and returns its MR (NULL if there is none): the caller owns the MR */
struct ibv_mr* RemoveIBVBufferCache(IBVBufferCache *lista,void *addr)
{
	Buffer *actual = lista->primero;
	Buffer *anterior = NULL;

	while(actual!=NULL)
	{
		if(actual->buffer.addr == addr)
		{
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

		anterior=actual;
		actual=actual->siguiente;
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
