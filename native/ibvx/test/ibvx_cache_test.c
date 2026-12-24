/*
 * Tests of the cache of registered memory (IBVBufferCache.h) without an RDMA device: the memory regions are made up, the cache only keeps their
 * addresses. What was registered before the owner of the memory said that it may have moved (IBV_MemoryMayHaveMoved) must not be found again, and
 * it must not be released while an operation uses it. When there is no room for more, the one that was used least recently goes first.
 */
#include <stdio.h>
#include "ibvx.h"
#include "IBVBufferCache.h"

static int failures = 0;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "FAILED: %s\n", what); failures++; } else fprintf(stderr, "ok: %s\n", what); } while(0)

static char memory[3][64];
static struct ibv_mr region[4];

#define MANY	5000

/* What does not fit any more: the least recently used first, and never one that is in use */
static void the_oldest_first(void)
{
	static struct ibv_mr mr[3];
	IBVBufferCache cache;
	int i;

	CrearIBVBufferCache(&cache);
	CHECK(IBVBufferCacheTakeIdle(&cache) == NULL, "an empty cache has nothing to give");

	for(i = 0; i < 3; i++)
	{
		mr[i].addr = memory[i];
		InsertarIBVBufferCache(&cache, memory[i], 64, &mr[i], IBVBufferCacheEpoch(), 0);
	}

	CHECK(cache.bytes == 3 * 64, "the memory that is registered");
	CHECK(IBVBufferCacheTakeIdle(&cache) == NULL, "all are in use");

	for(i = 0; i < 3; i++)
		IBVBufferCacheRelease(&cache, &mr[i]);

	/* The first one is used again: the second one is now the oldest */
	IBVBufferCacheAcquire(&cache, memory[0], 64);
	IBVBufferCacheRelease(&cache, &mr[0]);
	IBVBufferCacheAcquire(&cache, memory[2], 64);
	CHECK(IBVBufferCacheTakeIdle(&cache) == &mr[1], "the least recently used");
	CHECK(IBVBufferCacheTakeIdle(&cache) == &mr[0], "then the next one, although the third one was registered later");
	CHECK(IBVBufferCacheTakeIdle(&cache) == NULL && cache.bytes == 64, "and the one in use stays");
	IBVBufferCacheRelease(&cache, &mr[2]);
	CHECK(IBVBufferCacheTakeAny(&cache) == &mr[2] && IBVBufferCacheTakeAny(&cache) == NULL && cache.bytes == 0, "at the end all of them are given");
}

static void many(void)
{
	static struct ibv_mr mr[MANY];
	static char large[MANY][16];
	IBVBufferCache cache;
	int i, found = 0, given = 0;

	CrearIBVBufferCache(&cache);

	for(i = 0; i < MANY; i++)
	{
		mr[i].addr = large[i];
		InsertarIBVBufferCache(&cache, large[i], 16, &mr[i], IBVBufferCacheEpoch(), 0);
		IBVBufferCacheRelease(&cache, &mr[i]);
	}

	for(i = MANY - 1; i >= 0; i--)
	{
		found += IBVBufferCacheAcquire(&cache, large[i], 16) == &mr[i];
		IBVBufferCacheRelease(&cache, &mr[i]);
	}

	CHECK(found == MANY && cache.tamano == MANY, "each one is found among many");

	for(i = MANY - 1; i >= 0; i--)
		given += IBVBufferCacheTakeIdle(&cache) == &mr[i];

	CHECK(given == MANY && IBVBufferCacheVacia(&cache), "and they leave in the order in which they were used");
}

int main(void)
{
	IBVBufferCache cache;
	uint32_t epoch;

	/* A region knows its memory */
	region[0].addr = memory[0];
	region[1].addr = memory[0];
	region[2].addr = memory[2];
	region[3].addr = memory[1];
	CrearIBVBufferCache(&cache);
	epoch = IBVBufferCacheEpoch();
	CHECK(IBVBufferCacheAcquire(&cache, memory[0], 64) == NULL, "an empty cache has nothing");

	/* An operation registers the memory, and uses it */
	CHECK(InsertarIBVBufferCache(&cache, memory[0], 64, &region[0], epoch, 0) == 0, "insert");
	CHECK(IBVBufferCacheRelease(&cache, &region[0]) == NULL, "what is current stays in the cache when it is not used any more");
	CHECK(IBVBufferCacheAcquire(&cache, memory[0], 32) == &region[0], "it is found again, also for a shorter message");
	CHECK(IBVBufferCacheAcquire(&cache, memory[0], 65) == NULL, "but not for a longer one");
	CHECK(IBVBufferCacheAcquire(&cache, memory[1], 64) == NULL, "nor for other memory");

	/* It is in use (by the acquire above) when the memory may have moved */
	IBV_MemoryMayHaveMoved();
	CHECK(IBVBufferCacheEpoch() != epoch, "a new epoch");
	CHECK(IBVBufferCacheAcquire(&cache, memory[0], 64) == NULL, "what was registered before is not found");
	CHECK(IBVBufferCacheTakeOld(&cache) == NULL, "and it is not given for release while it is in use");

	/* The same memory is registered again, while the old registration is still in use */
	CHECK(InsertarIBVBufferCache(&cache, memory[0], 64, &region[1], IBVBufferCacheEpoch(), 0) == 0, "insert again");
	CHECK(IBVBufferCacheAcquire(&cache, memory[0], 64) == &region[1], "the new one is found");
	CHECK(IBVBufferCacheRelease(&cache, &region[0]) == &region[0], "the old one is given for release when its last user ends");
	CHECK(IBVBufferCacheRelease(&cache, &region[1]) == NULL && IBVBufferCacheRelease(&cache, &region[1]) == NULL, "the new one had two users");
	CHECK(cache.tamano == 1, "only the new one is left");

	/* Not in use when the memory may have moved */
	IBV_MemoryMayHaveMoved();
	CHECK(IBVBufferCacheTakeOld(&cache) == &region[1] && IBVBufferCacheTakeOld(&cache) == NULL, "it is given for release, once");
	CHECK(IBVBufferCacheVacia(&cache), "and the cache is empty");

	/* A registration that began before the memory may have moved, and that enters the cache afterwards */
	epoch = IBVBufferCacheEpoch();
	IBV_MemoryMayHaveMoved();
	CHECK(InsertarIBVBufferCache(&cache, memory[2], 64, &region[2], epoch, 0) == 0, "insert with the epoch of the start of the registration");
	CHECK(IBVBufferCacheAcquire(&cache, memory[2], 64) == NULL, "it is old from the beginning");
	CHECK(IBVBufferCacheRelease(&cache, &region[2]) == &region[2], "and it is given for release");

	/* The memory of the library itself does not move */
	CHECK(InsertarIBVBufferCache(&cache, memory[1], 64, &region[3], IBVBufferCacheEpoch(), 1) == 0, "insert memory of the library");
	CHECK(IBVBufferCacheRelease(&cache, &region[3]) == NULL, "not in use");
	IBV_MemoryMayHaveMoved();
	CHECK(IBVBufferCacheTakeOld(&cache) == NULL, "it is never old");
	CHECK(IBVBufferCacheTakeIdle(&cache) == NULL && cache.bytes == 0, "it is not given to make room, nor counted");
	CHECK(IBVBufferCacheAcquire(&cache, memory[1], 64) == &region[3], "and it is still found");
	CHECK(RemoveIBVBufferCache(&cache, memory[1]) == &region[3] && IBVBufferCacheVacia(&cache), "until the library takes it out");

	the_oldest_first();
	many();
	return failures == 0 ? 0 : 1;
}
