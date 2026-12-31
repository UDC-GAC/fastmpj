/*
 * A message that is longer than the receive is an error of the receive, and nothing may be written past its end. Open MPI (4.1 and 5.0, with the
 * PML ob1) returns the error, but it reads the whole message into the buffer when it takes the data straight from the memory of the sender, which
 * is what it does with a large message between two processes of a node. So this test runs the receives of mpidev between two processes, started by
 * mpirun, with guards after the array of the receive and after every buffer of the pool of copies, which it replaces with its own. The messages
 * that fit have to arrive whole, whatever mpidev does to avoid the error.
 *
 * The other error of ob1 is with a message that a process sends to itself when the receive was posted first: Open MPI (4.1 and 5.0) does not say
 * that a short one was truncated, so mpidev has to find it out. The processes do that as well, each one on its own.
 *
 * It calls the JNI functions with an environment that only has what they use: an array of Java is a struct with its memory.
 */
#include <jni.h>
#include <mpi.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.h"
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest.h"
#include "fmpj_copy_pool.h"

#define GUARD_BYTES (2 * 1024 * 1024)
#define GUARD_BYTE 0x5A
#define CONTEXT 1

typedef struct { jint length; void *data; } fake_array;
typedef struct { jlong handle, pending; jint context; } fake_request;
typedef struct { jint rank, tag, bytes; } fake_status;

extern jclass CL_xxdev_XxDevException, CL_xxdev_XxDevTruncateException;
extern jfieldID FID_xxdev_mpidev_MPIRequest_handle, FID_xxdev_mpidev_MPIRequest_pending, FID_xxdev_mpidev_MPIRequest_context;
extern jfieldID FID_xxdev_status_rank, FID_xxdev_status_tag, FID_xxdev_status_bytes;
extern void mpidev_complete_send(JNIEnv *env, jobject request);

static int rank, failures;
static int thrown, thrown_truncate;

/* ---- The pool of copies, with a guard after each buffer ---- */

typedef struct { size_t bytes; char padding[64 - sizeof(size_t)]; } pool_header;

static size_t bytes_past(const unsigned char *guard)
{
	size_t i, past = 0;

	for(i = 0; i < GUARD_BYTES; i++)
		past += guard[i] != GUARD_BYTE;

	return past;
}

static const char *what = "";

static void check_guard(const unsigned char *guard, const char *where)
{
	size_t past = bytes_past(guard);

	if(past != 0)
	{
		fprintf(stderr, "mpidev_truncation_test: %s: %zu bytes were written past the end of %s\n", what, past, where);
		failures++;
	}
}

void *fmpj_copy_pool_get(size_t bytes)
{
	pool_header *header = aligned_alloc(64, (sizeof(pool_header) + bytes + GUARD_BYTES + 63) / 64 * 64);

	header->bytes = bytes;
	memset((char *)(header + 1) + bytes, GUARD_BYTE, GUARD_BYTES);
	return header + 1;
}

void fmpj_copy_pool_put(void *buffer)
{
	if(buffer == NULL)
		return;

	pool_header *header = (pool_header *)buffer - 1;

	check_guard((unsigned char *)buffer + header->bytes, "the buffer of a non-blocking receive");
	free(header);
}

void fmpj_copy_pool_drain(void)
{
}

/* ---- The part of JNI that the device uses ---- */

static void *JNICALL get_critical(JNIEnv *env, jarray array, jboolean *copy) { return ((fake_array *)array)->data; }
static void JNICALL release_critical(JNIEnv *env, jarray array, void *data, jint mode) { }
static jint *JNICALL get_ints(JNIEnv *env, jintArray array, jboolean *copy) { return ((fake_array *)array)->data; }
static void JNICALL release_ints(JNIEnv *env, jintArray array, jint *data, jint mode) { }
static jsize JNICALL get_length(JNIEnv *env, jarray array) { return ((fake_array *)array)->length; }
static jobject JNICALL new_global(JNIEnv *env, jobject object) { return object; }
static void JNICALL delete_global(JNIEnv *env, jobject object) { }
static void JNICALL set_static_int(JNIEnv *env, jclass clazz, jfieldID field, jint value) { }
static jclass JNICALL find_class(JNIEnv *env, const char *name) { return NULL; }

/* A field is identified by its offset in the struct, plus one because a null field would be hidden by the ones that nobody set */
#define FIELD(type, name) ((jfieldID)(uintptr_t)(offsetof(type, name) + 1))
#define AT(object, field) ((char *)(object) + (uintptr_t)(field) - 1)

static void JNICALL set_int(JNIEnv *env, jobject object, jfieldID field, jint value) { memcpy(AT(object, field), &value, sizeof(value)); }
static void JNICALL set_long(JNIEnv *env, jobject object, jfieldID field, jlong value) { memcpy(AT(object, field), &value, sizeof(value)); }
static jint JNICALL get_int(JNIEnv *env, jobject object, jfieldID field) { jint value; memcpy(&value, AT(object, field), sizeof(value)); return value; }
static jlong JNICALL get_long(JNIEnv *env, jobject object, jfieldID field) { jlong value; memcpy(&value, AT(object, field), sizeof(value)); return value; }

static jint JNICALL throw_new(JNIEnv *env, jclass clazz, const char *message)
{
	thrown++;
	thrown_truncate += clazz == CL_xxdev_XxDevTruncateException;
	return 0;
}

/* ---- The test ---- */

enum { RECV, IRECV_WAIT, IRECV_TEST, WAYS };
static const char *way_names[] = {"recv", "irecv and iwait", "irecv and itest"};

static void fail(const char *problem, long got)
{
	fprintf(stderr, "mpidev_truncation_test: %s: %s (%ld)\n", what, problem, got);
	failures++;
}

/* Rank 0 sends a message of n ints, and then another of 3; rank 1 receives the first one with room for `room` ints */
static void run(JNIEnv *env, int way, int room, int n, int posted_first)
{
	char name[160];
	jobject device = NULL;
	int i, token = 0;

	snprintf(name, sizeof(name), "%s with room for %d ints of a message of %d, %s", way_names[way], room, n, posted_first ? "posted first" : "already there");
	what = name;

	if(rank == 0)
	{
		jint *data = malloc((n + 1) * sizeof(jint));
		jint next[] = {n, 2, 3};
		fake_array message = {n, data}, after = {3, next};

		for(i = 0; i < n; i++)
			data[i] = i + 1;

		if(posted_first)
			MPI_Recv(&token, 1, MPI_INT, 1, 9, MPI_COMM_WORLD, MPI_STATUS_IGNORE);

		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendInteger(env, device, (jintArray)&message, 1, 5, CONTEXT, 0, n);
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendInteger(env, device, (jintArray)&after, 1, 5, CONTEXT, 0, 3);
		free(data);
	}
	else
	{
		jint *data = malloc(room * sizeof(jint) + GUARD_BYTES);
		jint next[3] = {0, 0, 0};
		fake_array target = {room, data}, after = {3, next};
		fake_request request;
		fake_status status = {-1, -1, -1};

		memset(data, GUARD_BYTE, room * sizeof(jint) + GUARD_BYTES);
		memset(&request, 0, sizeof(request));
		thrown = thrown_truncate = 0;

		if(way != RECV)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvInteger(env, device, (jintArray)&target, 0, 5, CONTEXT, 0, room, (jobject)&request);

		if(posted_first)
			MPI_Send(&token, 1, MPI_INT, 0, 9, MPI_COMM_WORLD);

		if(way == RECV)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvInteger(env, device, (jintArray)&target, 0, 5, CONTEXT, 0, room, (jobject)&status);
		else if(way == IRECV_WAIT)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeIwait(env, (jobject)&request, (jobject)&status, request.handle);
		else
			while(!Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeItest(env, (jobject)&request, (jobject)&status, request.handle) && !thrown)
				;

		check_guard((unsigned char *)(data + room), "the array");

		if(n > room)
		{
			if(thrown != 1 || thrown_truncate != 1)
				fail("exceptions of truncation, 1 was expected", thrown_truncate);
		}
		else
		{
			if(thrown != 0)
				fail("exceptions, none was expected", thrown);

			if(status.bytes != n * (jint)sizeof(jint) || status.rank != 0 || status.tag != 5)
				fail("wrong status, bytes", status.bytes);

			for(i = 0; i < n && data[i] == i + 1; i++)
				;

			if(i < n)
				fail("wrong data at the element", i);

			/* What the message does not fill is not touched */
			for(i = n; i < room && data[i] == 0x5A5A5A5A; i++)
				;

			if(i < room)
				fail("an element after the message was changed", i);
		}

		if(way != RECV && request.pending != 0)
			fail("the buffer of the receive was not released", 1);

		thrown = 0;
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvInteger(env, device, (jintArray)&after, 0, 5, CONTEXT, 0, 3, (jobject)&status);

		if(thrown != 0 || next[0] != n || next[1] != 2 || next[2] != 3)
			fail("the message after it did not arrive right", next[0]);

		free(data);
	}
}

/* As run, with bytes: a non-blocking receive gives MPI room for more bytes, so mpidev has to find out by itself that the message was longer */
static void run_bytes(JNIEnv *env, int way, int room, int n)
{
	char name[160];
	jobject device = NULL;
	jbyte data[] = {1, 2, 3, 4};
	fake_array array = {rank == 0 ? n : room, data};
	fake_request request;
	fake_status status = {-1, -1, -1};
	int i;

	snprintf(name, sizeof(name), "%s with room for %d bytes of a message of %d", way_names[way], room, n);
	what = name;

	if(rank == 0)
	{
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendByte(env, device, (jbyteArray)&array, 1, 6, CONTEXT, 0, n);
		return;
	}

	memset(data, GUARD_BYTE, sizeof(data));
	memset(&request, 0, sizeof(request));
	thrown = thrown_truncate = 0;

	if(way == RECV)
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvByte(env, device, (jbyteArray)&array, 0, 6, CONTEXT, 0, room, (jobject)&status);
	else
	{
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvByte(env, device, (jbyteArray)&array, 0, 6, CONTEXT, 0, room, (jobject)&request);

		if(way == IRECV_WAIT)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeIwait(env, (jobject)&request, (jobject)&status, request.handle);
		else
			while(!Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeItest(env, (jobject)&request, (jobject)&status, request.handle) && !thrown)
				;
	}

	if(thrown != (n > room) || thrown_truncate != (n > room))
		fail("exceptions of truncation", thrown_truncate);

	for(i = n > room ? room : 0; i < (int)sizeof(data); i++)
		if(data[i] != (n <= room && i < n ? i + 1 : GUARD_BYTE))
			fail("wrong data at the byte", i);
}

enum { SEND, ISEND, ISSEND, SENDS };
static const char *send_names[] = {"send", "isend", "issend"};

/*
 * A process receives a message of n elements (ints, or bytes if bytes is not 0) from itself, with room for `room`, and then another one. The blocking
 * send and receive are used only when they do not wait for an operation that comes later.
 */
static void run_self(JNIEnv *env, int send, int way, int bytes, int room, int n, int posted_first)
{
	char name[200];
	jobject device = NULL;
	size_t element = bytes ? 1 : sizeof(jint), i;
	unsigned char *data = malloc(room * element + GUARD_BYTES), *sent = malloc(n * element + 1);
	jbyte next[] = {0, 0, 0}, last[] = {7, 8, 9};
	fake_array target = {room, data}, message = {n, sent}, after = {3, next}, second = {3, last};
	fake_request receive, request;
	fake_status status = {-1, -1, -1};
	int step;

	snprintf(name, sizeof(name), "rank %d to itself: %s, %s with room for %d %s of a message of %d, %s", rank, send_names[send], way_names[way], room,
		bytes ? "bytes" : "ints", n, posted_first ? "posted first" : "already there");
	what = name;

	for(i = 0; i < n * element; i++)
		sent[i] = i % 89 + 1;

	memset(data, GUARD_BYTE, room * element + GUARD_BYTES);
	memset(&receive, 0, sizeof(receive));
	memset(&request, 0, sizeof(request));
	thrown = thrown_truncate = 0;

	for(step = 0; step < 2; step++)
		if(step == posted_first)
		{
			if(send == SEND && bytes)
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendByte(env, device, (jbyteArray)&message, rank, 7, CONTEXT, 0, n);
			else if(send == SEND)
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendInteger(env, device, (jintArray)&message, rank, 7, CONTEXT, 0, n);
			else if(send == ISEND && bytes)
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendByte(env, device, (jbyteArray)&message, rank, 7, CONTEXT, 0, n, (jobject)&request);
			else if(send == ISEND)
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendInteger(env, device, (jintArray)&message, rank, 7, CONTEXT, 0, n, (jobject)&request);
			else if(bytes)
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendByte(env, device, (jbyteArray)&message, rank, 7, CONTEXT, 0, n, (jobject)&request);
			else
				Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendInteger(env, device, (jintArray)&message, rank, 7, CONTEXT, 0, n, (jobject)&request);
		}
		else if(way == RECV && bytes)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvByte(env, device, (jbyteArray)&target, rank, 7, CONTEXT, 0, room, (jobject)&status);
		else if(way == RECV)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvInteger(env, device, (jintArray)&target, rank, 7, CONTEXT, 0, room, (jobject)&status);
		else if(bytes)
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvByte(env, device, (jbyteArray)&target, rank, 7, CONTEXT, 0, room, (jobject)&receive);
		else
			Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvInteger(env, device, (jintArray)&target, rank, 7, CONTEXT, 0, room, (jobject)&receive);

	if(thrown != 0 && way != RECV)
		fail("exceptions before the receive was completed", thrown);

	if(way == IRECV_WAIT)
		Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeIwait(env, (jobject)&receive, (jobject)&status, receive.handle);
	else if(way == IRECV_TEST)
		while(!Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIRecvRequest_nativeItest(env, (jobject)&receive, (jobject)&status, receive.handle) && !thrown)
			;

	if(thrown != (n > room) || thrown_truncate != (n > room))
		fail("exceptions of truncation", thrown_truncate);

	if(n <= room && (status.bytes != (jint)(n * element) || status.rank != rank || status.tag != 7))
		fail("wrong status, bytes", status.bytes);

	check_guard(data + room * element, "the array");

	for(i = 0; i < room * element && n <= room; i++)
		if(data[i] != (i < n * element ? sent[i] : GUARD_BYTE))
		{
			fail("wrong data at the byte", i);
			break;
		}

	if(send != SEND)
	{
		MPI_Request handle = (MPI_Request)request.handle;

		MPI_Wait(&handle, MPI_STATUS_IGNORE);
		mpidev_complete_send(env, (jobject)&request);
	}

	if(receive.pending != 0)
		fail("the buffer of the receive was not released", 1);

	thrown = 0;
	Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendByte(env, device, (jbyteArray)&second, rank, 7, CONTEXT, 0, 3, (jobject)&request);
	Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvByte(env, device, (jbyteArray)&after, rank, 7, CONTEXT, 0, 3, (jobject)&status);
	MPI_Wait((MPI_Request *)&request.handle, MPI_STATUS_IGNORE);
	mpidev_complete_send(env, (jobject)&request);

	if(thrown != 0 || memcmp(next, last, 3) != 0)
		fail("the message after it did not arrive right", next[0]);

	free(data);
	free(sent);
}

int main(void)
{
	static const int rooms[] = {0, 1, 2, 4, 17, 100, 20000, 300000};
	/* The largest is less than the guards */
	static const int longer[] = {1, 6, 1100, 300000};
	struct JNINativeInterface_ functions;
	JNIEnv env = &functions;
	jint members[] = {0, 1};
	fake_array world = {2, members};
	int way, r, l, posted, size, send, bytes, total = 0;

	memset(&functions, 0, sizeof(functions));
	functions.GetPrimitiveArrayCritical = get_critical;
	functions.ReleasePrimitiveArrayCritical = release_critical;
	functions.GetIntArrayElements = get_ints;
	functions.ReleaseIntArrayElements = release_ints;
	functions.GetArrayLength = get_length;
	functions.NewGlobalRef = new_global;
	functions.DeleteGlobalRef = delete_global;
	functions.SetStaticIntField = set_static_int;
	functions.FindClass = find_class;
	functions.SetIntField = set_int;
	functions.SetLongField = set_long;
	functions.GetIntField = get_int;
	functions.GetLongField = get_long;
	functions.ThrowNew = throw_new;

	CL_xxdev_XxDevException = (jclass)&functions;
	CL_xxdev_XxDevTruncateException = (jclass)&members;
	FID_xxdev_mpidev_MPIRequest_handle = FIELD(fake_request, handle);
	FID_xxdev_mpidev_MPIRequest_pending = FIELD(fake_request, pending);
	FID_xxdev_mpidev_MPIRequest_context = FIELD(fake_request, context);
	FID_xxdev_status_rank = FIELD(fake_status, rank);
	FID_xxdev_status_tag = FIELD(fake_status, tag);
	FID_xxdev_status_bytes = FIELD(fake_status, bytes);

	Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeInit(&env, NULL);
	MPI_Comm_rank(MPI_COMM_WORLD, &rank);
	MPI_Comm_size(MPI_COMM_WORLD, &size);

	if(size != 2)
	{
		fprintf(stderr, "mpidev_truncation_test: it needs 2 processes (mpirun -np 2), not %d\n", size);
		MPI_Abort(MPI_COMM_WORLD, 2);
	}

	Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeCreateContext(&env, NULL, CONTEXT, (jintArray)&world);

	for(way = 0; way < WAYS; way++)
		for(posted = 0; posted < 2; posted++)
			for(r = 0; r < (int)(sizeof(rooms) / sizeof(rooms[0])); r++)
			{
				run(&env, way, rooms[r], rooms[r], posted);
				run(&env, way, rooms[r], rooms[r] / 2, posted);
				total += 2;

				for(l = 0; l < (int)(sizeof(longer) / sizeof(longer[0])); l++, total++)
					run(&env, way, rooms[r], rooms[r] + longer[l], posted);
			}

	for(way = 0; way < WAYS; way++)
		for(r = 0; r < 4; r++)
			for(l = 0; l < 5; l++, total++)
				run_bytes(&env, way, r, l);

	for(send = 0; send < SENDS; send++)
		for(way = 0; way < WAYS; way++)
			for(posted = 0; posted < 2; posted++)
			{
				if(posted ? way == RECV : send == SEND)
					continue;

				for(bytes = 0; bytes < 2; bytes++)
					for(r = 0; r < (int)(sizeof(rooms) / sizeof(rooms[0])); r++)
					{
						run_self(&env, send, way, bytes, rooms[r], rooms[r], posted);
						run_self(&env, send, way, bytes, rooms[r], rooms[r] / 2, posted);
						total += 2;

						for(l = 0; l < (int)(sizeof(longer) / sizeof(longer[0])); l++, total++)
							run_self(&env, send, way, bytes, rooms[r], rooms[r] + longer[l], posted);
					}
			}

	MPI_Allreduce(MPI_IN_PLACE, &failures, 1, MPI_INT, MPI_SUM, MPI_COMM_WORLD);

	if(rank == 0)
		printf("mpidev_truncation_test: %d receives, %d failures\n", total, failures);

	MPI_Finalize();
	return failures != 0;
}
