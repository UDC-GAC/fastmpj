/*
 * Test of the pool of copy buffers (native/common/fmpj_copy_pool). The mode in argv[1] says which limits the environment sets (CMake does it):
 *   default   no variable: 128M in total, 64M the largest buffer kept
 *   small     MAX_BYTES=1M, MAX_BUFFER=256K
 *   off       FMPJ_COPY_POOL=0
 *   invalid   unusable values, the defaults are used and the problem is reported
 */
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "fmpj_copy_pool.h"

static int failures = 0;

#define CHECK(cond) \
	do { if(!(cond)) { fprintf(stderr, "%s:%d: check failed: %s\n", __FILE__, __LINE__, #cond); failures++; } } while(0)

static fmpj_copy_pool_stats stats(void)
{
	fmpj_copy_pool_stats s;

	fmpj_copy_pool_get_stats(&s);
	return s;
}

static void test_alignment_and_capacity(void)
{
	size_t sizes[] = {0, 1, 255, 256, 257, 1000, 4096, 65536, 65537, 1u << 20, (1u << 20) + 1, 5u << 20, 70u << 20};
	size_t i;

	for(i = 0; i < sizeof(sizes) / sizeof(sizes[0]); i++)
	{
		void *buf = fmpj_copy_pool_get(sizes[i]);
		size_t capacity;

		CHECK(buf != NULL);

		if(buf == NULL)
			continue;

		capacity = fmpj_copy_pool_capacity(buf);
		CHECK(((uintptr_t)buf & 63) == 0);
		CHECK(capacity >= sizes[i]);
		/* four steps per power of two: at most a quarter is wasted (the smallest class is 256 bytes) */
		CHECK(capacity <= (sizes[i] > 256 ? sizes[i] + sizes[i] / 4 + 1 : 256));
		/* all of it can be written */
		memset(buf, 0xA5, capacity);
		fmpj_copy_pool_put(buf);
	}

	fmpj_copy_pool_put(NULL);
}

static void test_reuse(void)
{
	fmpj_copy_pool_stats before, after;
	void *first, *second;

	fmpj_copy_pool_drain();
	before = stats();
	first = fmpj_copy_pool_get(100000);
	fmpj_copy_pool_put(first);
	second = fmpj_copy_pool_get(99000);	/* same class */

	after = stats();
	CHECK(second == first);
	CHECK(after.hits == before.hits + 1);
	CHECK(after.gets == before.gets + 2);
	fmpj_copy_pool_put(second);

	/* another class is another buffer */
	first = fmpj_copy_pool_get(100000);
	second = fmpj_copy_pool_get(400000);
	CHECK(first != second);
	fmpj_copy_pool_put(first);
	fmpj_copy_pool_put(second);
	fmpj_copy_pool_drain();
	CHECK(stats().idle_bytes == 0 && stats().idle_buffers == 0);
}

/* A buffer that is put back twice is reported and kept out of the lists: it must not be handed out to two users */
static void test_double_put(void)
{
	void *buf, *a, *b;

	fmpj_copy_pool_drain();
	buf = fmpj_copy_pool_get(5000);
	fmpj_copy_pool_put(buf);
	fmpj_copy_pool_put(buf);
	CHECK(stats().idle_buffers == 1);
	a = fmpj_copy_pool_get(5000);
	b = fmpj_copy_pool_get(5000);
	CHECK(a != b);
	fmpj_copy_pool_put(a);
	fmpj_copy_pool_put(b);
	fmpj_copy_pool_drain();
}

/* Limits of 1M in total and 256K for a buffer */
static void test_limits(void)
{
	void *bufs[16];
	int i;
	fmpj_copy_pool_stats s;

	fmpj_copy_pool_drain();

	/* a buffer over the largest one that is kept goes straight back to free */
	bufs[0] = fmpj_copy_pool_get(300 * 1024);
	fmpj_copy_pool_put(bufs[0]);
	s = stats();
	CHECK(s.idle_bytes == 0);
	CHECK(s.released >= 1);

	/* ten buffers of 200K: the idle ones never exceed 1M, and the rest were freed */
	for(i = 0; i < 10; i++)
		bufs[i] = fmpj_copy_pool_get(200 * 1024);

	for(i = 0; i < 10; i++)
		fmpj_copy_pool_put(bufs[i]);

	s = stats();
	CHECK(s.idle_bytes <= 1024 * 1024);
	CHECK(s.idle_buffers >= 1);
	CHECK(s.idle_buffers < 10);

	fmpj_copy_pool_drain();
	CHECK(stats().idle_bytes == 0);
}

static void test_off(void)
{
	void *buf = fmpj_copy_pool_get(5000);
	void *again;

	CHECK(buf != NULL && ((uintptr_t)buf & 63) == 0);
	fmpj_copy_pool_put(buf);
	again = fmpj_copy_pool_get(5000);
	CHECK(stats().hits == 0);
	CHECK(stats().idle_bytes == 0);
	CHECK(again != NULL);
	fmpj_copy_pool_put(again);
}

/* The default limits are in force after unusable values: 8M is kept, and 70M is not (larger than the 64M of the default) */
static void test_defaults(void)
{
	void *a = fmpj_copy_pool_get(8u << 20);
	void *b = fmpj_copy_pool_get(70u << 20);

	fmpj_copy_pool_put(a);
	fmpj_copy_pool_put(b);
	CHECK(stats().idle_buffers == 1);
	CHECK(stats().idle_bytes >= 8u << 20);
	fmpj_copy_pool_drain();
}

#define THREADS 8
#define ROUNDS 20000

typedef struct
{
	unsigned id;
	unsigned seed;
	int corrupt;
} worker_t;

static void *worker(void *arg)
{
	worker_t *w = arg;
	unsigned char *bufs[4];
	size_t sizes[4];
	int round, k;

	for(round = 0; round < ROUNDS; round++)
	{
		for(k = 0; k < 4; k++)
		{
			/* from a few bytes to about 300K, so that several classes (and the limit of the small mode) are used */
			sizes[k] = 1 + (size_t)(rand_r(&w->seed) % (300 * 1024));
			bufs[k] = fmpj_copy_pool_get(sizes[k]);

			if(bufs[k] == NULL)
			{
				w->corrupt++;
				return NULL;
			}

			/* a pattern that belongs to this thread and this buffer: another thread using the same buffer would break it */
			memset(bufs[k], (int)((w->id << 4) | (unsigned)k), sizes[k]);
		}

		for(k = 0; k < 4; k++)
		{
			size_t i;

			for(i = 0; i < sizes[k]; i += 509)
			{
				if(bufs[k][i] != (unsigned char)((w->id << 4) | (unsigned)k))
					w->corrupt++;
			}

			if(bufs[k][sizes[k] - 1] != (unsigned char)((w->id << 4) | (unsigned)k))
				w->corrupt++;

			fmpj_copy_pool_put(bufs[k]);
		}
	}

	return NULL;
}

static void test_threads(int limited)
{
	pthread_t threads[THREADS];
	worker_t workers[THREADS];
	fmpj_copy_pool_stats s;
	int i;

	for(i = 0; i < THREADS; i++)
	{
		workers[i].id = (unsigned)i;
		workers[i].seed = 1000u + (unsigned)i;
		workers[i].corrupt = 0;
		CHECK(pthread_create(&threads[i], NULL, worker, &workers[i]) == 0);
	}

	for(i = 0; i < THREADS; i++)
	{
		pthread_join(threads[i], NULL);
		CHECK(workers[i].corrupt == 0);
	}

	s = stats();

	if(limited)
		CHECK(s.idle_bytes <= 1024 * 1024);

	fmpj_copy_pool_drain();
	CHECK(stats().idle_bytes == 0 && stats().idle_buffers == 0);
}

int main(int argc, char **argv)
{
	const char *mode = argc > 1 ? argv[1] : "default";

	if(strcmp(mode, "default") == 0)
	{
		test_alignment_and_capacity();
		test_reuse();
		test_double_put();
		test_threads(0);
		CHECK(stats().hits > 0);
	}
	else if(strcmp(mode, "small") == 0)
	{
		test_alignment_and_capacity();
		test_limits();
		test_threads(1);
	}
	else if(strcmp(mode, "off") == 0)
	{
		test_alignment_and_capacity();
		test_off();
		test_threads(0);
		CHECK(stats().hits == 0);
	}
	else if(strcmp(mode, "invalid") == 0)
	{
		test_defaults();
	}
	else
	{
		fprintf(stderr, "unknown mode %s\n", mode);
		return 2;
	}

	if(failures != 0)
		fprintf(stderr, "copy_pool_test %s: %d checks failed\n", mode, failures);

	return failures != 0;
}
