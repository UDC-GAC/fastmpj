#ifndef FMPJ_COPY_POOL_H
#define FMPJ_COPY_POOL_H

#include <stddef.h>
#include <stdint.h>

/*
 * Pool of the buffers that hold the data of a non-blocking operation while the transport uses it. A device whose library reads (a send) or
 * writes (a receive) memory after the call has returned cannot hand it the array of Java, which the garbage collector may move, so it
 * copies the data of a send when the operation is posted and gives a receive a buffer of its own, and the data goes to the array when the
 * request completes. Taking such a buffer from malloc and returning it to free on every operation costs, for large messages, an mmap and
 * the page faults of fresh pages; the pool keeps the buffers that were released and hands them out again.
 *
 * A buffer is 64 bytes aligned and its size is rounded up to a class (four steps between each power of two, so at most 25 % is wasted).
 * The idle buffers are limited by the total of bytes and by the size of each one, so the pool cannot grow without bound: a buffer that
 * does not fit is freed when it is put back. It is thread safe.
 *
 * Only for memory that needs no registration with the transport. A device that registers its buffers by address (ibvx, ugnidev) needs
 * its own pool, which also deregisters a buffer that it releases.
 *
 * Configuration, read once from the environment at the first use (a size is a decimal number with an optional K, M or G):
 *   FMPJ_COPY_POOL             0 disables the pool: every buffer is allocated and freed (the same aligned allocation, nothing is kept)
 *   FMPJ_COPY_POOL_MAX_BYTES   total size of the idle buffers (default 128M)
 *   FMPJ_COPY_POOL_MAX_BUFFER  the largest buffer that is kept, a larger one is always freed (default 64M)
 * An invalid value is reported once on stderr and the default is used.
 *
 * The functions are hidden: every library that uses the pool has its own copy, so two devices in one process do not share it.
 */
#define FMPJ_COPY_POOL_API __attribute__((visibility("hidden")))

typedef struct
{
	uint64_t gets;		/* buffers requested */
	uint64_t hits;		/* of them, served by an idle buffer of the pool */
	uint64_t released;	/* buffers freed when they were put back, because of the limits */
	uint64_t idle_bytes;	/* size of the idle buffers now */
	uint64_t idle_buffers;	/* number of idle buffers now */
} fmpj_copy_pool_stats;

/* A buffer of at least bytes (also 0), 64 bytes aligned, or NULL if there is no memory */
FMPJ_COPY_POOL_API void *fmpj_copy_pool_get(size_t bytes);

/* Gives the buffer back; it must not be used afterwards. NULL is ignored */
FMPJ_COPY_POOL_API void fmpj_copy_pool_put(void *buffer);

/* The usable size of a buffer of the pool (at least what was requested) */
FMPJ_COPY_POOL_API size_t fmpj_copy_pool_capacity(const void *buffer);

/* Frees all the idle buffers (when the device finishes) */
FMPJ_COPY_POOL_API void fmpj_copy_pool_drain(void);

FMPJ_COPY_POOL_API void fmpj_copy_pool_get_stats(fmpj_copy_pool_stats *stats);

#endif
