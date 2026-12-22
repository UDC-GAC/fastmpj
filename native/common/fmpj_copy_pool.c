#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fmpj_copy_pool.h"

/*
 * Every buffer is one block: a header of one cache line followed by the data, so the data is 64 bytes aligned, the buffer knows its class
 * (put needs no size) and there is no second allocation.
 *
 * Sizes up to MIN_CAPACITY form class 0. Above it each power of two is divided into four steps (capacity = a multiple of a quarter of the
 * power of two that contains the size), which wastes at most a quarter and keeps the number of classes small: class k >= 1 is step
 * (k-1) % 4 of the power of two 2^(8 + (k-1) / 4).
 */
#define HEADER_SIZE 64u
#define MIN_CAPACITY 256u
#define STEPS_BITS 2
#define MAX_CLASS_BITS 32	/* the classes go up to 4G; a buffer larger than the limit is never kept anyway */
#define NUM_CLASSES (1 + ((MAX_CLASS_BITS - 8) << STEPS_BITS))
#define UNCACHED (-1)

#define MAGIC_IN_USE 0xF3A9C0DEu
#define MAGIC_IDLE 0xF3A9100Eu

#define DEFAULT_MAX_BYTES ((uint64_t)128 << 20)
#define DEFAULT_MAX_BUFFER ((uint64_t)64 << 20)

typedef struct block
{
	struct block *next;	/* in the list of its class while it is idle */
	size_t capacity;	/* size of the data */
	int cls;		/* class, or UNCACHED */
	uint32_t magic;
} block;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_once_t configured = PTHREAD_ONCE_INIT;
static block *idle[NUM_CLASSES];
static uint64_t idle_bytes, idle_buffers, gets, hits, released;
static uint64_t max_bytes = DEFAULT_MAX_BYTES, max_buffer = DEFAULT_MAX_BUFFER;

/* A decimal number with an optional K, M or G; returns 0 and leaves the value alone if there is anything else */
static int parse_size(const char *text, uint64_t *value)
{
	char *end;
	unsigned long long n;

	if(text[0] < '0' || text[0] > '9')
		return 0;

	errno = 0;
	n = strtoull(text, &end, 10);

	if(errno != 0)
		return 0;

	if(*end == 'K' || *end == 'k')
		n <<= 10, end++;
	else if(*end == 'M' || *end == 'm')
		n <<= 20, end++;
	else if(*end == 'G' || *end == 'g')
		n <<= 30, end++;

	if(*end != '\0')
		return 0;

	*value = n;
	return 1;
}

static void read_size_variable(const char *name, uint64_t *value)
{
	const char *text = getenv(name);

	if(text != NULL && !parse_size(text, value))
		fprintf(stderr, "fmpj copy pool: ignoring %s=%s (a size such as 64M is expected), using %llu bytes\n", name, text, (unsigned long long)*value);
}

static void configure(void)
{
	const char *enabled = getenv("FMPJ_COPY_POOL");

	read_size_variable("FMPJ_COPY_POOL_MAX_BYTES", &max_bytes);
	read_size_variable("FMPJ_COPY_POOL_MAX_BUFFER", &max_buffer);

	if(enabled != NULL && strcmp(enabled, "0") == 0)
		max_bytes = 0;
}

/* Capacity and class of a request; the class is UNCACHED for a buffer that the pool never keeps */
static size_t classify(size_t bytes, int *cls)
{
	size_t capacity;

	if(bytes <= MIN_CAPACITY)
	{
		capacity = MIN_CAPACITY;
		*cls = 0;
	}
	else
	{
		size_t n = bytes - 1;
		int msb = (int)(sizeof(size_t) * 8 - 1) - __builtin_clzl(n);
		size_t unit = (size_t)1 << (msb - STEPS_BITS);
		int step = (int)(n / unit) - (1 << STEPS_BITS);	/* 0 to 3 */

		capacity = (n / unit + 1) * unit;
		*cls = 1 + ((msb - 8) << STEPS_BITS) + step;
	}

	if(capacity > max_buffer || *cls >= NUM_CLASSES)
		*cls = UNCACHED;

	return capacity;
}

void *fmpj_copy_pool_get(size_t bytes)
{
	int cls;
	size_t capacity;
	block *b;
	void *memory;

	if(bytes > SIZE_MAX / 2)
		return NULL;

	pthread_once(&configured, configure);
	capacity = classify(bytes, &cls);

	pthread_mutex_lock(&lock);
	gets++;

	if(cls != UNCACHED && idle[cls] != NULL)
	{
		b = idle[cls];
		idle[cls] = b->next;
		idle_bytes -= b->capacity;
		idle_buffers--;
		hits++;
		pthread_mutex_unlock(&lock);
		b->magic = MAGIC_IN_USE;
		return (char *)b + HEADER_SIZE;
	}

	pthread_mutex_unlock(&lock);

	if(cls == UNCACHED)
		capacity = (bytes + 63) & ~(size_t)63;

	if(posix_memalign(&memory, 64, HEADER_SIZE + capacity) != 0)
		return NULL;

	b = memory;
	b->next = NULL;
	b->capacity = capacity;
	b->cls = cls;
	b->magic = MAGIC_IN_USE;
	return (char *)b + HEADER_SIZE;
}

void fmpj_copy_pool_put(void *buffer)
{
	block *b;

	if(buffer == NULL)
		return;

	b = (block *)((char *)buffer - HEADER_SIZE);

	if(b->magic != MAGIC_IN_USE)
	{
		/* a buffer that was already given back, or memory that does not come from here: keep it out of the lists */
		fprintf(stderr, "fmpj copy pool: invalid buffer %p put back (%s)\n", buffer, b->magic == MAGIC_IDLE ? "it was already put back" : "not a buffer of the pool");
		return;
	}

	pthread_mutex_lock(&lock);

	if(b->cls != UNCACHED && idle_bytes + b->capacity <= max_bytes)
	{
		b->magic = MAGIC_IDLE;
		b->next = idle[b->cls];
		idle[b->cls] = b;
		idle_bytes += b->capacity;
		idle_buffers++;
		pthread_mutex_unlock(&lock);
		return;
	}

	released++;
	pthread_mutex_unlock(&lock);
	b->magic = 0;
	free(b);
}

size_t fmpj_copy_pool_capacity(const void *buffer)
{
	return ((const block *)((const char *)buffer - HEADER_SIZE))->capacity;
}

void fmpj_copy_pool_drain(void)
{
	int cls;
	block *list = NULL, *b;

	pthread_mutex_lock(&lock);

	for(cls = 0; cls < NUM_CLASSES; cls++)
	{
		while((b = idle[cls]) != NULL)
		{
			idle[cls] = b->next;
			b->next = list;
			list = b;
		}
	}

	idle_bytes = 0;
	idle_buffers = 0;
	pthread_mutex_unlock(&lock);

	while((b = list) != NULL)
	{
		list = b->next;
		b->magic = 0;
		free(b);
	}
}

void fmpj_copy_pool_get_stats(fmpj_copy_pool_stats *stats)
{
	pthread_mutex_lock(&lock);
	stats->gets = gets;
	stats->hits = hits;
	stats->released = released;
	stats->idle_bytes = idle_bytes;
	stats->idle_buffers = idle_buffers;
	pthread_mutex_unlock(&lock);
}
