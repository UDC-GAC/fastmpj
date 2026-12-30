#include <jni.h>
#include "es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice.h"
#include "xxdev_mpidev_const.h"
#include "fmpj_copy_pool.h"
#include <mpi.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include <limits.h>

static JavaVM *jvm;

jclass   CL_xxdev_Status;
jclass   CL_xxdev_XxDevException;
jclass   CL_xxdev_XxDevTruncateException;
jclass	 CL_xxdev_mpidev_MPIRequest;

jfieldID FID_xxdev_mpidev_MPIDevice_myRank;
jfieldID FID_xxdev_mpidev_MPIDevice_nprocs;
jfieldID FID_xxdev_mpidev_MPIRequest_handle;
jfieldID FID_xxdev_mpidev_MPIRequest_pending;
jfieldID FID_xxdev_mpidev_MPIRequest_context;
jfieldID FID_xxdev_mpidev_MPIRequest_datatype;
jfieldID FID_xxdev_mpidev_MPIRequest_datatypeSize;
jfieldID FID_xxdev_status_rank;
jfieldID FID_xxdev_status_tag;
jfieldID FID_xxdev_status_bytes;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved)
{
	JNIEnv *env;        
	jvm=vm; 

  	if (JNI_OK!=(*vm)->GetEnv(vm,(void **)&env,JNI_VERSION_1_4))
    		exit(-1);

	return JNI_VERSION_1_4;
}

/*
 * Throws an XxDevException that describes an error of MPI, if rc is one, and tells whether it did. JNI calls are not allowed
 * between GetPrimitiveArrayCritical and ReleasePrimitiveArrayCritical, so a caller that holds an array releases it first.
 */
int mpidev_failed(JNIEnv *env, int rc, const char *call)
{
	char text[MPI_MAX_ERROR_STRING];
	char message[MPI_MAX_ERROR_STRING + 64];
	int length = 0;
	int errorClass = MPI_ERR_OTHER;

	if(rc == MPI_SUCCESS)
		return 0;

	MPI_Error_string(rc, text, &length);
	MPI_Error_class(rc, &errorClass);
	snprintf(message, sizeof(message), "%s failed: %s", call, text);

	/* A message longer than the receive is the error of the receiver: mpi reports it as MPIErrTruncate */
	(*env)->ThrowNew(env, errorClass == MPI_ERR_TRUNCATE ? CL_xxdev_XxDevTruncateException : CL_xxdev_XxDevException, message);
	return 1;
}

int rank;
static int world_size;
int MPI_BYTE_SIZE;
int MPI_INT_SIZE;
int MPI_LONG_SIZE;
int MPI_SHORT_SIZE;
int MPI_FLOAT_SIZE;
int MPI_DOUBLE_SIZE;
int MPI_CHAR_SIZE;

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeInit
 * Signature: ()V
 */
/* The largest tag that the MPI of this run accepts: 2147483647 in Open MPI with ob1 but 8388607 with UCX. The standard guarantees 32767 only. */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeTagUpperBound
  (JNIEnv *env, jobject jthis)
{
	int *value = NULL;
	int flag = 0;

	MPI_Comm_get_attr(MPI_COMM_WORLD, MPI_TAG_UB, &value, &flag);

	return flag && value != NULL ? *value : 32767;
}

/*
 * Whether a receive can write past the end of its buffer when the message is longer. The PML ob1 of Open MPI does (seen with 4.1 and 5.0): when
 * it takes a large message straight from the memory of the sender (between the processes of a node, or over a network that reads remote memory)
 * it reads the length of the message, not the one of the receive, and only then returns MPI_ERR_TRUNCATE. UCX does not. The variables of the
 * tool interface of MPI tell which one is in use, because Open MPI only shows those of the components that it has selected. Any other PML is
 * taken as unsafe.
 *
 * TODO: https://github.com/open-mpi/ompi/pull/14788 fixes it (not merged on 2026-12-30). Once there are releases with it, leave the protection for
 * the older ones only (MPI_Get_library_version), and remove it when they are not supported any more.
 */
static int receives_overrun = 0;

static void mpidev_find_overrun(void)
{
#ifdef OPEN_MPI
	int provided, index;

	receives_overrun = 1;

	if(MPI_T_init_thread(MPI_THREAD_SINGLE, &provided) != MPI_SUCCESS)
		return;

	if(MPI_T_cvar_get_index("pml_ucx_priority", &index) == MPI_SUCCESS)
		receives_overrun = 0;

	MPI_T_finalize();
#endif
}

JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeInit
  (JNIEnv *env, jobject jthis)
{
	int nprocs;

	/* There are no command line arguments to give: MPI-2 allows NULL, and an argc and an argv that were not set are read by MPI_Init */
	MPI_Init(NULL, NULL);

	/* With the default handler an error of MPI (a message longer than the buffer, for example) aborts the whole job */
	MPI_Comm_set_errhandler(MPI_COMM_WORLD, MPI_ERRORS_RETURN);
        MPI_Comm_rank(MPI_COMM_WORLD, &rank);
        MPI_Comm_size(MPI_COMM_WORLD, &nprocs);

	mpidev_find_overrun();

	MPI_Type_size(MPI_BYTE, &MPI_BYTE_SIZE);
	MPI_Type_size(MPI_INT, &MPI_INT_SIZE);
	MPI_Type_size(MPI_LONG, &MPI_LONG_SIZE);
	MPI_Type_size(MPI_SHORT, &MPI_SHORT_SIZE);
	MPI_Type_size(MPI_FLOAT, &MPI_FLOAT_SIZE);
	MPI_Type_size(MPI_DOUBLE, &MPI_DOUBLE_SIZE);
	MPI_Type_size(MPI_CHAR, &MPI_CHAR_SIZE);
	
	(*env)->SetStaticIntField(env,jthis,FID_xxdev_mpidev_MPIDevice_myRank,rank);
	world_size = nprocs;
	(*env)->SetStaticIntField(env,jthis,FID_xxdev_mpidev_MPIDevice_nprocs,nprocs);
}

/*
 * The contexts. The messages of a context must be seen only by the receives and probes of the same context, also when they ask for any tag,
 * and the tag of MPI cannot do it (a receive for MPI_ANY_TAG takes the messages of every context). A context is a communicator of MPI, which
 * is what MPI offers to keep messages apart: Device.createContext makes it (it is collective over the processes of the context, as the
 * creation of a communicator is) and Device.freeContext frees it. The communicator has the processes of the context, so its ranks are not
 * those of the world: the ranks that the device layer uses are translated in both directions.
 */
typedef struct mpidev_context
{
	int id;
	MPI_Comm comm;
	int size;
	int *world;			/* The rank in the world of each rank of the communicator */
	int *local;			/* The rank in the communicator of each rank of the world, -1 if the process is not in the context */
	struct mpidev_context *next;
} mpidev_context;

#define MPIDEV_CONTEXT_BUCKETS 1024

static mpidev_context *contexts[MPIDEV_CONTEXT_BUCKETS];

static mpidev_context **mpidev_bucket(int id)
{
	return &contexts[((unsigned int)id) % MPIDEV_CONTEXT_BUCKETS];
}

/* The context, or NULL with an XxDevException if it was not created */
static mpidev_context *mpidev_context_of(JNIEnv *env, int id)
{
	mpidev_context *context;
	char message[96];

	for(context = *mpidev_bucket(id); context != NULL; context = context->next)
		if(context->id == id)
			return context;

	snprintf(message, sizeof(message), "mpidev: the context %d was not created (Device.createContext)", id);
	(*env)->ThrowNew(env, CL_xxdev_XxDevException, message);
	return NULL;
}

/* The rank in the communicator of a process of the world, or -1 with an XxDevException if it is not in the context */
static int mpidev_peer(JNIEnv *env, mpidev_context *context, int world_rank)
{
	char message[112];

	if(world_rank >= 0 && world_rank < world_size && context->local[world_rank] >= 0)
		return context->local[world_rank];

	snprintf(message, sizeof(message), "mpidev: the process %d is not in the context %d", world_rank, context->id);
	(*env)->ThrowNew(env, CL_xxdev_XxDevException, message);
	return -1;
}

/* The rank in the world of the source of a message, as MPI gives it (a rank of the communicator of the context) */
int mpidev_source_of(JNIEnv *env, jobject request, int comm_rank)
{
	mpidev_context *context = mpidev_context_of(env, (*env)->GetIntField(env,request,FID_xxdev_mpidev_MPIRequest_context));

	return context == NULL ? comm_rank : context->world[comm_rank];
}

JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeCreateContext
  (JNIEnv *env, jobject jthis, jint id, jintArray members)
{
	int n = (*env)->GetArrayLength(env, members);
	jint *ranks = (*env)->GetIntArrayElements(env, members, 0);
	mpidev_context *context = malloc(sizeof(mpidev_context));
	MPI_Group world_group, group;
	int i, rc;

	if(context == NULL || ranks == NULL)
	{
		free(context);
		(*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/OutOfMemoryError"), "mpidev: no memory for a context");
		return;
	}

	context->id = id;
	context->size = n;
	context->world = malloc(n * sizeof(int));
	context->local = malloc(world_size * sizeof(int));

	if(context->world == NULL || context->local == NULL)
	{
		free(context->world);
		free(context->local);
		free(context);
		(*env)->ReleaseIntArrayElements(env, members, ranks, JNI_ABORT);
		(*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/OutOfMemoryError"), "mpidev: no memory for a context");
		return;
	}

	for(i = 0; i < world_size; i++)
		context->local[i] = -1;

	for(i = 0; i < n; i++)
	{
		context->world[i] = ranks[i];
		context->local[ranks[i]] = i;
	}

	MPI_Comm_group(MPI_COMM_WORLD, &world_group);
	MPI_Group_incl(world_group, n, context->world, &group);
	rc = MPI_Comm_create_group(MPI_COMM_WORLD, group, id, &context->comm);
	MPI_Group_free(&group);
	MPI_Group_free(&world_group);
	(*env)->ReleaseIntArrayElements(env, members, ranks, JNI_ABORT);

	if(mpidev_failed(env, rc, "MPI_Comm_create_group"))
	{
		free(context->world);
		free(context->local);
		free(context);
		return;
	}

	context->next = *mpidev_bucket(id);
	*mpidev_bucket(id) = context;
}

JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeFreeContext
  (JNIEnv *env, jobject jthis, jint id)
{
	mpidev_context **link = mpidev_bucket(id);
	mpidev_context *context = mpidev_context_of(env, id);

	if(context == NULL)
		return;

	while(*link != context)
		link = &(*link)->next;

	*link = context->next;

	mpidev_failed(env, MPI_Comm_free(&context->comm), "MPI_Comm_free");
	free(context->world);
	free(context->local);
	free(context);
}

/*
 * The memory of a non-blocking operation. MPI reads (a send) or writes (a receive) it after the JNI call has returned, and the array of
 * Java cannot be used for that: it can only be held between GetPrimitiveArrayCritical and ReleasePrimitiveArrayCritical, and the garbage
 * collector may move it afterwards. So a send copies the data when it is posted, and a receive gets a buffer of its own and the data is
 * copied to the array when the request completes. The request keeps the pointer in its field "pending" and the operation that completes it
 * releases it. The buffers come from the pool of the devices (native/common/fmpj_copy_pool.h), so a large message does not cost an mmap and
 * fresh pages every time; a buffer goes back to the pool only after MPI_Wait or MPI_Test says that MPI is done with it.
 */
typedef struct
{
	void *data;
	size_t bytes;
	jarray array;		/* A global reference to the array of a receive, NULL for a send */
	size_t offset;		/* Where the data goes in the array, in bytes */
	size_t head;		/* The bytes before the gap (see mpidev_gap_type), 0 if there is no gap */
} mpidev_pending;

/* Where the data goes on after the gap, a multiple of the alignment of the buffer */
#define MPIDEV_GAP_END 128

/*
 * The type of a receive of 2 bytes or more that never writes past them: the first ones (head), a gap up to MPIDEV_GAP_END, and the others. MPI
 * cannot read the message straight into a buffer with a gap, so Open MPI copies it piece by piece and stops at the end of the type (see
 * receives_overrun). It has to be made of bytes, whatever the message is made of: with a type of ints, Open MPI (5.0.11, ob1 over uct or tcp) puts
 * the data in the wrong place, without any error, when an element is divided between two pieces (https://github.com/open-mpi/ompi/issues/11193).
 */
static int mpidev_gap_type(int bytes, size_t *head, MPI_Datatype *gap)
{
	int lengths[2];
	MPI_Aint displacements[2] = {0, MPIDEV_GAP_END};
	int rc;

	/* 64 bytes keep the copy of the others aligned */
	lengths[0] = bytes > 64 ? 64 : 1;
	lengths[1] = bytes - lengths[0];
	*head = lengths[0];
	rc = MPI_Type_create_hindexed(2, lengths, displacements, MPI_BYTE, gap);

	return rc == MPI_SUCCESS ? MPI_Type_commit(gap) : rc;
}

static void mpidev_pending_free(JNIEnv *env, mpidev_pending *pending)
{
	if(pending->array != NULL)
		(*env)->DeleteGlobalRef(env, pending->array);

	fmpj_copy_pool_put(pending->data);
	free(pending);
}

static mpidev_pending *mpidev_pending_new(JNIEnv *env, size_t bytes)
{
	mpidev_pending *pending = malloc(sizeof(mpidev_pending));

	if(pending != NULL)
	{
		pending->data = fmpj_copy_pool_get(bytes);
		pending->bytes = bytes;
		pending->array = NULL;
		pending->offset = 0;
		pending->head = 0;

		if(pending->data == NULL)
		{
			free(pending);
			pending = NULL;
		}
	}

	if(pending == NULL)
		(*env)->ThrowNew(env, (*env)->FindClass(env, "java/lang/OutOfMemoryError"), "mpidev: no memory for the buffer of a non-blocking operation");

	return pending;
}

/* The copy of the data of a send, or NULL (with the exception thrown) if there is no memory */
static mpidev_pending *mpidev_copy_for_send(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype)
{
	int size;
	void *buffer;
	mpidev_pending *pending;

	MPI_Type_size(datatype, &size);
	pending = mpidev_pending_new(env, (size_t)count * size);

	if(pending == NULL)
		return NULL;

	buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
	{
		mpidev_pending_free(env, pending);
		return NULL;
	}

	memcpy(pending->data, ((char*)buffer)+offset, pending->bytes);
	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);

	return pending;
}

static mpidev_pending *mpidev_take_pending(JNIEnv *env, jobject request)
{
	mpidev_pending *pending = (mpidev_pending *)(intptr_t)(*env)->GetLongField(env,request,FID_xxdev_mpidev_MPIRequest_pending);

	if(pending != NULL)
		(*env)->SetLongField(env,request,FID_xxdev_mpidev_MPIRequest_pending,0);

	return pending;
}

/* A send has completed (or failed): its copy is no longer needed */
void mpidev_complete_send(JNIEnv *env, jobject request)
{
	mpidev_pending *pending = mpidev_take_pending(env, request);

	if(pending != NULL)
		mpidev_pending_free(env, pending);
}

/*
 * A receive has completed: the bytes that arrived go to its array (none if it failed, whose data is unspecified). A receive with a gap has room for
 * two bytes at least, so a message that is longer than what the program asked for may have fitted: that is an error here, not in MPI.
 */
void mpidev_complete_recv(JNIEnv *env, jobject request, jint received)
{
	mpidev_pending *pending = mpidev_take_pending(env, request);
	int truncated;

	if(pending == NULL)
		return;

	truncated = received > 0 && (size_t)received > pending->bytes;

	if(received > 0 && !truncated && pending->array != NULL)
	{
		char *array = (*env)->GetPrimitiveArrayCritical(env,pending->array,0);

		if(array != NULL)
		{
			size_t head = (size_t)received < pending->head ? (size_t)received : pending->head;

			memcpy(array+pending->offset, pending->data, head);
			memcpy(array+pending->offset+head, (char*)pending->data+(head > 0 ? MPIDEV_GAP_END : 0), received-head);
			(*env)->ReleasePrimitiveArrayCritical(env,pending->array,array,0);
		}
	}

	mpidev_pending_free(env, pending);

	if(truncated)
		mpidev_failed(env, MPI_ERR_TRUNCATE, "MPI_Irecv");
}

void nativeSend(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint rankDst, jint tag, jint context)
{
	mpidev_context *ctx = mpidev_context_of(env, context);
	int dst;

	if(ctx == NULL)
		return;

	dst = mpidev_peer(env, ctx, rankDst);

	if(dst < 0)
		return;

	int mpi_tag;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeSend: MPI_Send() done with rankDst %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,rankDst,tag,context,count,mpi_tag,mpi_tag);
	#endif

	int rc = MPI_Send(((char*)buffer)+offset, count, datatype, dst, mpi_tag, ctx->comm);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
	mpidev_failed(env, rc, "MPI_Send");
}

void nativeSsend(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint rankDst, jint tag, jint context)
{
	mpidev_context *ctx = mpidev_context_of(env, context);
	int dst;

	if(ctx == NULL)
		return;

	dst = mpidev_peer(env, ctx, rankDst);

	if(dst < 0)
		return;

	int mpi_tag;

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);
	
	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeSsend: MPI_Ssend() done with rankDst %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,rankDst,tag,context,count,mpi_tag,mpi_tag);
	#endif

	int rc = MPI_Ssend(((char*)buffer)+offset, count, datatype, dst, mpi_tag, ctx->comm);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,JNI_ABORT);
	mpidev_failed(env, rc, "MPI_Ssend");
}

void nativeIsend(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint rankDst, jint tag, jint context, jobject req)
{
	mpidev_context *ctx = mpidev_context_of(env, context);
	int dst;

	if(ctx == NULL)
		return;

	dst = mpidev_peer(env, ctx, rankDst);

	if(dst < 0)
		return;

	int mpi_tag;

	MPI_Request request;
	mpidev_pending *pending = mpidev_copy_for_send(env, buf, offset, count, datatype);

	if(pending == NULL)
		return;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeIsend: MPI_Isend() done with rankDst %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,rankDst,tag,context,count,mpi_tag,mpi_tag);
	#endif

	int rc = MPI_Isend(pending->data, count, datatype, dst, mpi_tag, ctx->comm, &request);

	if(mpidev_failed(env, rc, "MPI_Isend"))
	{
		mpidev_pending_free(env, pending);
		return;
	}

	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_handle,(jlong)request);
	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_pending,(jlong)(intptr_t)pending);
}

void nativeIssend(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint rankDst, jint tag, jint context, jobject req)
{
	mpidev_context *ctx = mpidev_context_of(env, context);
	int dst;

	if(ctx == NULL)
		return;

	dst = mpidev_peer(env, ctx, rankDst);

	if(dst < 0)
		return;

	int mpi_tag;

	MPI_Request request;
	mpidev_pending *pending = mpidev_copy_for_send(env, buf, offset, count, datatype);

	if(pending == NULL)
		return;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeIssend: MPI_Issend() done with rankDst %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,rankDst,tag,context,count,mpi_tag,mpi_tag);
	#endif

	int rc = MPI_Issend(pending->data, count, datatype, dst, mpi_tag, ctx->comm, &request);

	if(mpidev_failed(env, rc, "MPI_Issend"))
	{
		mpidev_pending_free(env, pending);
		return;
	}

	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_handle,(jlong)request);
	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_pending,(jlong)(intptr_t)pending);
}

/* Takes out of MPI a message that does not fit in its receive. Its data is not needed, so it goes to a receive of two bytes that cannot be overrun. */
static void mpidev_discard(MPI_Message *message)
{
	char data[MPIDEV_GAP_END + 1];
	size_t head;
	MPI_Datatype gap;

	if(mpidev_gap_type(2, &head, &gap) != MPI_SUCCESS)
		return;

	MPI_Mrecv(data, 1, gap, message, MPI_STATUS_IGNORE);
	MPI_Type_free(&gap);
}

void nativeRecv(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint datatypeSize, jint rankSrc, jint tag, jint context, jobject status)
{
	mpidev_context *ctx = mpidev_context_of(env, context);

	if(ctx == NULL)
		return;

	MPI_Status statusMPI;
	int mpi_tag;
	int rtag;
	int mpi_rank_src = rankSrc;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	if(tag == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_TAG)
		mpi_tag = MPI_ANY_TAG;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_SOURCE)
		mpi_rank_src = MPI_ANY_SOURCE;
	else if((mpi_rank_src = mpidev_peer(env, ctx, rankSrc)) < 0)
		return;

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeRecv: MPI_Mprobe() rankSrc %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,mpi_rank_src,tag,context,count,mpi_tag,mpi_tag);
	#endif

	MPI_Message message;

	/* The length of the message is checked before the array is given to an MPI that would write past its end */
	if(receives_overrun)
	{
		MPI_Count bytes;

		if(mpidev_failed(env, MPI_Mprobe(mpi_rank_src, mpi_tag, ctx->comm, &message, &statusMPI), "MPI_Mprobe"))
			return;

		MPI_Get_elements_x(&statusMPI, MPI_BYTE, &bytes);

		if(bytes > (MPI_Count)count * datatypeSize)
		{
			mpidev_discard(&message);
			mpidev_failed(env, MPI_ERR_TRUNCATE, "MPI_Recv");
			return;
		}
	}

	void *buffer = (*env)->GetPrimitiveArrayCritical(env,buf,0);

	if(buffer == NULL)
		exit(-1);

	int rc = receives_overrun ? MPI_Mrecv(((char*)buffer)+offset, count, datatype, &message, &statusMPI)
		: MPI_Recv(((char*)buffer)+offset, count, datatype, mpi_rank_src, mpi_tag, ctx->comm, &statusMPI);

	(*env)->ReleasePrimitiveArrayCritical(env,buf,buffer,0);

	if(mpidev_failed(env, rc, "MPI_Recv"))
		return;

	MPIDEV_GET_TAG(statusMPI.MPI_TAG, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ctx->world[statusMPI.MPI_SOURCE]);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	MPI_Get_count(&statusMPI, (MPI_Datatype) datatype, &count);
	(*env)->SetIntField(env,status,FID_xxdev_status_bytes,count*datatypeSize);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeRecv: MPI_Recv() done with rankSrc %d rtag %d count %d (mpi_tag %u<0x%x>)\n",rank,statusMPI.MPI_SOURCE,rtag,count,statusMPI.MPI_TAG,statusMPI.MPI_TAG);
	#endif
}

void nativeIrecv(JNIEnv *env, jarray buf, jint offset, jint count, MPI_Datatype datatype, jint datatypeSize, jint rankSrc, jint tag, jint context, jobject req)
{
	mpidev_context *ctx = mpidev_context_of(env, context);

	if(ctx == NULL)
		return;

	MPI_Request requestMPI;
	int mpi_tag;
	int mpi_rank_src = rankSrc;
	int rc;
	mpidev_pending *pending;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	if(tag == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_TAG)
		mpi_tag = MPI_ANY_TAG;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_SOURCE)
		mpi_rank_src = MPI_ANY_SOURCE;
	else if((mpi_rank_src = mpidev_peer(env, ctx, rankSrc)) < 0)
		return;

	MPI_Datatype type = datatype;
	size_t bytes = (size_t)count * datatypeSize;
	/* The length of a block of a type is an int, so a receive of 2 GB or more goes without the protection */
	int protect = receives_overrun && bytes <= INT_MAX;
	/* With a gap there are two bytes at least, even if the program asks for fewer (see mpidev_complete_recv) */
	int room = protect && bytes < 2 ? 2 : (int)bytes;

	pending = mpidev_pending_new(env, protect ? (size_t)room + MPIDEV_GAP_END : bytes);

	if(pending == NULL)
		return;

	pending->bytes = bytes;

	if(protect && mpidev_failed(env, mpidev_gap_type(room, &pending->head, &type), "MPI_Type_create_hindexed"))
	{
		mpidev_pending_free(env, pending);
		return;
	}

	pending->array = (*env)->NewGlobalRef(env,buf);
	pending->offset = offset;

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeRecv: MPI_Recv() rankSrc %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,mpi_rank_src,tag,context,count,mpi_tag,mpi_tag);
	#endif

	rc = MPI_Irecv(pending->data, protect ? 1 : count, type, mpi_rank_src, mpi_tag, ctx->comm, &requestMPI);

	if(protect)
		MPI_Type_free(&type);

	if(mpidev_failed(env, rc, "MPI_Irecv"))
	{
		mpidev_pending_free(env, pending);
		return;
	}

	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_handle,(jlong)requestMPI);
	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_pending,(jlong)(intptr_t)pending);
	(*env)->SetIntField(env,req,FID_xxdev_mpidev_MPIRequest_context,context);
	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_datatype,(jlong)datatype);
	(*env)->SetIntField(env,req,FID_xxdev_mpidev_MPIRequest_datatypeSize,(jint)datatypeSize);
}

void nativeIrecvDirect(JNIEnv *env, jobject buf, jint length, jint rankSrc, jint tag, jint context, jobject req)
{
	mpidev_context *ctx = mpidev_context_of(env, context);

	if(ctx == NULL)
		return;

	MPI_Request requestMPI;
	int mpi_tag;
	int mpi_rank_src = rankSrc;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	if(tag == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_TAG)
		mpi_tag = MPI_ANY_TAG;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_SOURCE)
		mpi_rank_src = MPI_ANY_SOURCE;
	else if((mpi_rank_src = mpidev_peer(env, ctx, rankSrc)) < 0)
		return;

        void *buffer = (*env)->GetDirectBufferAddress(env, buf);

	if(buffer == NULL)
		exit(-1);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeRecv: MPI_Recv() rankSrc %d tag %d context %d count %d (mpi_tag %u<0x%x>)\n",rank,mpi_rank_src,tag,context,count,mpi_tag,mpi_tag);
	#endif

	if(mpidev_failed(env, MPI_Irecv(buffer, length, MPI_BYTE, mpi_rank_src, mpi_tag, ctx->comm, &requestMPI), "MPI_Irecv"))
		return;

	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_handle,(jlong)requestMPI);
	(*env)->SetIntField(env,req,FID_xxdev_mpidev_MPIRequest_context,context);
	(*env)->SetLongField(env,req,FID_xxdev_mpidev_MPIRequest_datatype,(jlong)MPI_BYTE);
	(*env)->SetIntField(env,req,FID_xxdev_mpidev_MPIRequest_datatypeSize,(jint)MPI_BYTE_SIZE);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset,count,MPI_BYTE,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jint),count,MPI_INT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jlong),count,MPI_LONG,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jshort),count,MPI_SHORT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSend(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendByte
 * Signature: ([BIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset,count,MPI_BYTE,rankDst,tag,context);	
}


/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendInteger
 * Signature: ([IIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jint),count,MPI_INT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendDouble
 * Signature: ([DIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendFloat
 * Signature: ([FIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendLong
 * Signature: ([JIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jlong),count,MPI_LONG,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendShort
 * Signature: ([SIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jshort),count,MPI_SHORT,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendBoolean
 * Signature: ([ZIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeSsendCharacter
 * Signature: ([CIIIII)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeSsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count)
{
	nativeSsend(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,rankDst,tag,context);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset,count,MPI_BYTE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jint),count,MPI_INT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jlong),count,MPI_LONG,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jshort),count,MPI_SHORT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIsendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIsendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIsend(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset,count,MPI_BYTE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jint),count,MPI_INT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jlong),count,MPI_LONG,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jshort),count,MPI_SHORT,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIssendCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPISendRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIssendCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankDst, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIssend(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,rankDst,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset,count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jint),count,MPI_INT,MPI_INT_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,MPI_DOUBLE_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,MPI_FLOAT_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jlong),count,MPI_LONG,MPI_LONG_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jshort),count,MPI_SHORT,MPI_SHORT_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeRecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeRecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject status)
{
	nativeRecv(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,MPI_CHAR_SIZE,rankSrc,tag,context,status);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvDirect
 * Signature: (Ljava/lang/Object;IIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvDirect
  (JNIEnv *env, jobject this, jobject buf, jint rankSrc, jint tag, jint context, jint length, jobject req)
{
	nativeIrecvDirect(env,buf,length,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvByte
 * Signature: ([BIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvByte
  (JNIEnv *env, jobject this, jbyteArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset,count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvInteger
 * Signature: ([IIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvInteger
  (JNIEnv *env, jobject this, jintArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jint),count,MPI_INT,MPI_INT_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvDouble
 * Signature: ([DIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvDouble
  (JNIEnv *env, jobject this, jdoubleArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jdouble),count,MPI_DOUBLE,MPI_DOUBLE_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvFloat
 * Signature: ([FIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvFloat
  (JNIEnv *env, jobject this, jfloatArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jfloat),count,MPI_FLOAT,MPI_FLOAT_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvLong
 * Signature: ([JIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvLong
  (JNIEnv *env, jobject this, jlongArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jlong),count,MPI_LONG,MPI_LONG_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvShort
 * Signature: ([SIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvShort
  (JNIEnv *env, jobject this, jshortArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jshort),count,MPI_SHORT,MPI_SHORT_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvBoolean
 * Signature: ([ZIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvBoolean
  (JNIEnv *env, jobject this, jbooleanArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jboolean),count,MPI_BYTE,MPI_BYTE_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIrecvCharacter
 * Signature: ([CIIIIILes/udc/gac/fastmpj/xxdev/mpidev/MPIRecvRequest;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIrecvCharacter
  (JNIEnv *env, jobject this, jcharArray buf, jint rankSrc, jint tag, jint context, jint offset, jint count, jobject req)
{
	nativeIrecv(env,buf,offset*sizeof(jchar),count*2,MPI_CHAR,MPI_CHAR_SIZE,rankSrc,tag,context,req);
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeProbe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeProbe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	mpidev_context *ctx = mpidev_context_of(env, context);

	if(ctx == NULL)
		return;

	MPI_Status statusMPI;
	int mpi_tag;
	int rtag;
	int mpi_rank_src = rankSrc;
	int count = 0;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	if(tag == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_TAG)
		mpi_tag = MPI_ANY_TAG;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_SOURCE)
		mpi_rank_src = MPI_ANY_SOURCE;
	else if((mpi_rank_src = mpidev_peer(env, ctx, rankSrc)) < 0)
		return;

	if(mpidev_failed(env, MPI_Probe(mpi_rank_src,mpi_tag,ctx->comm,&statusMPI), "MPI_Probe"))
		return;

	MPIDEV_GET_TAG(statusMPI.MPI_TAG, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ctx->world[statusMPI.MPI_SOURCE]);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	MPI_Get_count(&statusMPI, MPI_BYTE, &count);
        (*env)->SetIntField(env,status,FID_xxdev_status_bytes,count*MPI_BYTE_SIZE);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeProbe: MPI_Probe() done with rankSrc %d rtag %d (mpi_tag %u<0x%x>)\n",rank,statusMPI.MPI_SOURCE,rtag,statusMPI.MPI_TAG,statusMPI.MPI_TAG);
	#endif
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeIprobe
 * Signature: (IIILes/udc/gac/fastmpj/xxdev/Status;)I
 */
JNIEXPORT jint JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeIprobe
  (JNIEnv *env, jobject jthis, jint rankSrc, jint tag, jint context, jobject status)
{
	mpidev_context *ctx = mpidev_context_of(env, context);

	if(ctx == NULL)
		return 0;

	MPI_Status statusMPI;
	int mpi_tag;
	int rtag;
	int mpi_rank_src = rankSrc;
	int flag = 0;
	int count = 0;

	MPIDEV_SET_MPI_TAG(mpi_tag, tag, context)

	if(tag == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_TAG)
		mpi_tag = MPI_ANY_TAG;

	if(rankSrc == es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_ANY_SOURCE)
		mpi_rank_src = MPI_ANY_SOURCE;
	else if((mpi_rank_src = mpidev_peer(env, ctx, rankSrc)) < 0)
		return 0;

	if(mpidev_failed(env, MPI_Iprobe(mpi_rank_src,mpi_tag,ctx->comm,&flag,&statusMPI), "MPI_Iprobe"))
		return 0;

	if(flag == 0)
		return 0;

	MPIDEV_GET_TAG(statusMPI.MPI_TAG, rtag)

	(*env)->SetIntField(env,status,FID_xxdev_status_rank,ctx->world[statusMPI.MPI_SOURCE]);
	(*env)->SetIntField(env,status,FID_xxdev_status_tag,rtag);
	MPI_Get_count(&statusMPI, MPI_BYTE, &count);
        (*env)->SetIntField(env,status,FID_xxdev_status_bytes,count*MPI_BYTE_SIZE);

	#ifdef DEBUG
	fprintf(stderr,"Rank %d->nativeIprobe: MPI_Iprobe() done with rankSrc %d rtag %d (mpi_tag %u<0x%x>)\n",rank,statusMPI.MPI_SOURCE,rtag,statusMPI.MPI_TAG,statusMPI.MPI_TAG);
	#endif

	return 1;
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeFinish
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeFinish
  (JNIEnv *env, jobject jthis)
{
	fmpj_copy_pool_drain();
	MPI_Finalize();
}

/*
 * Class:     es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice
 * Method:    nativeDeviceInit
 * Signature: ()V
 */
JNIEXPORT void JNICALL Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeDeviceInit
  (JNIEnv *env, jclass device)
{
	/* Class cache */
  	CL_xxdev_Status = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/Status"));
  	CL_xxdev_XxDevException = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/XxDevException"));
  	CL_xxdev_XxDevTruncateException = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/XxDevTruncateException"));
  	CL_xxdev_mpidev_MPIRequest = (*env)->NewGlobalRef(env,(*env)->FindClass(env,"es/udc/gac/fastmpj/xxdev/mpidev/MPIRequest"));

	/* Field ID cache */
	FID_xxdev_mpidev_MPIDevice_myRank = (*env)->GetStaticFieldID(env,device,"myRank","I");
   	FID_xxdev_mpidev_MPIDevice_nprocs =(*env)->GetStaticFieldID(env,device,"nprocs","I");
	FID_xxdev_mpidev_MPIRequest_handle = (*env)->GetFieldID(env,CL_xxdev_mpidev_MPIRequest,"handle","J");
	FID_xxdev_mpidev_MPIRequest_pending = (*env)->GetFieldID(env,CL_xxdev_mpidev_MPIRequest,"pending","J");
	FID_xxdev_mpidev_MPIRequest_context = (*env)->GetFieldID(env,CL_xxdev_mpidev_MPIRequest,"context","I");
	FID_xxdev_mpidev_MPIRequest_datatype = (*env)->GetFieldID(env,CL_xxdev_mpidev_MPIRequest,"datatype","J");
	FID_xxdev_mpidev_MPIRequest_datatypeSize = (*env)->GetFieldID(env,CL_xxdev_mpidev_MPIRequest,"datatypeSize","I");
	FID_xxdev_status_rank = (*env)->GetFieldID(env,CL_xxdev_Status,"rank","I");
	FID_xxdev_status_tag = (*env)->GetFieldID(env,CL_xxdev_Status,"tag","I");
	FID_xxdev_status_bytes = (*env)->GetFieldID(env,CL_xxdev_Status,"bytes","I");
}
