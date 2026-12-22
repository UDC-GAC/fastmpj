/*
 * nativeInit of mpidev has to start MPI without giving it values that nobody set. It once passed to MPI_Init an argc and an argv that
 * it had not initialized, and Open MPI reads them (opal_argv_join): with the garbage of the stack of some programs the JVM died in
 * MPI_Init, with that of others it did not, so the same device passed some programs and crashed others.
 *
 * What the stack holds cannot be trusted to make that crash, so the test does not wait for it: it fills the stack with 0xFF right before
 * the call (the old code then finds argc = -1) and replaces MPI_Init with a function that refuses an argc that holds that value, before
 * the real one runs. The call is made from a function with padding, so that the frame of nativeInit lies inside what was filled whatever
 * the compiler does with the registers, and in a child process, so that a failure is a failed test and not the end of ctest.
 */
#include <jni.h>
#include <mpi.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>
#include <unistd.h>

#define EXIT_GARBAGE 3

extern void Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeInit(JNIEnv *env, jobject jthis);

/* Replaces MPI_Init (the definition of the executable wins over the one of the library) */
int MPI_Init(int *argc, char ***argv)
{
	if(argc != NULL && *argc == -1)
	{
		fprintf(stderr, "mpidev_init_test: MPI_Init was given an argc that nobody set (%d)\n", *argc);
		_exit(EXIT_GARBAGE);
	}

	if(argv != NULL && *argv == (char **) -1)
	{
		fprintf(stderr, "mpidev_init_test: MPI_Init was given an argv that nobody set (%p)\n", (void *) *argv);
		_exit(EXIT_GARBAGE);
	}

	return PMPI_Init(argc, argv);
}

/* nativeInit only stores the rank and the size in the fields of the Java class */
static void JNICALL set_static_int_field(JNIEnv *env, jclass clazz, jfieldID field, jint value)
{
	(void) env;
	(void) clazz;
	(void) field;
	(void) value;
}

static void poison_the_stack(void)
{
	volatile unsigned char garbage[65536];
	size_t i;

	for(i = 0; i < sizeof(garbage); i++)
		garbage[i] = 0xFF;
}

static void (*volatile poison)(void) = poison_the_stack;

/* The padding puts the frame of nativeInit well below the top of the filled area */
static void call_native_init(JNIEnv *env)
{
	volatile unsigned char padding[2048];

	padding[0] = 0;
	padding[sizeof(padding) - 1] = 0;
	Java_es_udc_gac_fastmpj_xxdev_mpidev_MPIDevice_nativeInit(env, NULL);
}

static void (*volatile call)(JNIEnv *) = call_native_init;

int main(void)
{
	pid_t child;
	int status;

	fflush(stdout);
	child = fork();

	if(child < 0)
	{
		perror("fork");
		return 2;
	}

	if(child == 0)
	{
		struct JNINativeInterface_ functions;
		JNIEnv env;

		memset(&functions, 0, sizeof(functions));
		functions.SetStaticIntField = set_static_int_field;
		env = &functions;

		poison();
		call(&env);
		MPI_Finalize();
		_exit(0);
	}

	if(waitpid(child, &status, 0) < 0)
	{
		perror("waitpid");
		return 2;
	}

	if(WIFSIGNALED(status))
	{
		fprintf(stderr, "mpidev_init_test: nativeInit died with signal %d\n", WTERMSIG(status));
		return 1;
	}

	if(WEXITSTATUS(status) != 0)
	{
		fprintf(stderr, "mpidev_init_test: nativeInit ended with exit status %d\n", WEXITSTATUS(status));
		return 1;
	}

	printf("mpidev_init_test: nativeInit started MPI without garbage in argc and argv\n");
	return 0;
}
