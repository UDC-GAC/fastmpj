/*
 * Tests of the cache of registered memory (IBVBufferCache.h) without an RDMA device: the memory regions are made up, the cache only keeps their
 * addresses. What was registered before the owner of the memory said that it may have moved (IBV_MemoryMayHaveMoved) must not be found again, and
 * it must not be released while an operation uses it.
 */
#include <stdio.h>
#include "ibvx.h"
#include "IBVBufferCache.h"

static int failures = 0;

#define CHECK(cond, what) do { if(!(cond)) { fprintf(stderr, "FAILED: %s\n", what); failures++; } else fprintf(stderr, "ok: %s\n", what); } while(0)

static char memory[3][64];
static struct ibv_mr region[4];

int main(void)
{
	IBVBufferCache cache;
	uint32_t epoch;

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
	CHECK(IBVBufferCacheAcquire(&cache, memory[1], 64) == &region[3], "and it is still found");
	CHECK(RemoveIBVBufferCache(&cache, memory[1]) == &region[3] && IBVBufferCacheVacia(&cache), "until the library takes it out");

	return failures == 0 ? 0 : 1;
}
