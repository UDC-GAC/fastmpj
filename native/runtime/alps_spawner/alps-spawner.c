#include <stdio.h>
#include <unistd.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <sys/types.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <sys/time.h>
#include <assert.h>
#include <pmi.h>
#include <gni_pub.h>

#define HOSTNAME_LEN 32
#define HOSTFILE_LEN 128
#define RANK_LEN 8
#define NPROCS_LEN 8

typedef struct peer_info
{
        char hostname[HOSTNAME_LEN];
	/* Only for ugnidev */
	unsigned int nic_id;		/* Device identifier: minor number of the GNI NIC */
	unsigned int nic_address;	/* GNI NIC address */
} peer_info_t;


char *fmpj_home;
int nprocs;
int local_nprocs;
int rank;
peer_info_t *peer_info;
peer_info_t my_info;
int *ivec_ptr;


static int createTempHostFile(char *path, const char *device)
{
	int i, fd;
	FILE *sfp;
	struct timeval tv;
	gettimeofday(&tv, 0);
	time_t t = time (NULL);
	struct tm* lt = localtime (&t);

	sprintf(path,"%s/logs/hostfile_%d-%d-%d_%d-%d-%d-%d_XXXXXX",fmpj_home,lt->tm_mday,lt->tm_mon+1,1900+lt->tm_year,lt->tm_hour,lt->tm_min,lt->tm_sec,tv.tv_usec/1000);

	fd = mkstemp(path);
	if (fd == -1)
		return -1;
 
	sfp = fdopen(fd, "w+");
	if (sfp == NULL)
	{
		close(fd);
		return -1;
	}
 
	/* Use temporary file */
	if(strcmp(device,"ugnidev") != 0)
	{
		for(i=0;i<nprocs;i++)
			fprintf(sfp, "%s\n", peer_info[i].hostname);
	}
	else
	{
		/* Format: nic_id:nic_address */
		for(i=0;i<nprocs;i++)
			fprintf(sfp, "%u:%u\n", peer_info[i].nic_id, peer_info[i].nic_address);
	}

	fclose(sfp);
	close(fd);

	return 0;
}

/*
 * allgather gather the requested information from all of the ranks.
 */
static void allgather(void *in, void *out, int len)
{
	static int      already_called = 0;
	int             i;
	char           *out_ptr;
	int             rc;
	char           *tmp_buf;

	if (!already_called)
	{
		ivec_ptr = (int *) malloc(sizeof(int) * nprocs);

		if(ivec_ptr == NULL)
			PMI_Abort(-1, "malloc for ivec_ptr failed");

		rc = PMI_Allgather(&rank, ivec_ptr, sizeof(int));

		if(rc != PMI_SUCCESS)
			PMI_Abort(rc, "PMI_Allgather failed");

		already_called = 1;
	}

	tmp_buf = (char *) malloc(nprocs * len);

	if(tmp_buf == NULL)
		PMI_Abort(-1, "malloc for tmp_buf failed");

	rc = PMI_Allgather(in, tmp_buf, len);

	if(rc != PMI_SUCCESS)
		PMI_Abort(rc, "PMI_Allgather failed");

	out_ptr = out;

	for (i = 0; i < nprocs; i++)
		memcpy(&out_ptr[len * ivec_ptr[i]], &tmp_buf[i * len], len);

	free(tmp_buf);
}

static unsigned int get_gni_nic_address(int device_id)
{
	int             alps_address = -1;
	int             alps_dev_id = -1;
	unsigned int    address,
			cpu_id;
	gni_return_t    status;
	int             i;
	char            *token,
			*p_ptr;
	
	p_ptr = getenv("PMI_GNI_DEV_ID");

	if (!p_ptr) {
		/*
		 * Get the nic address for the specified device.
		 */
		status = GNI_CdmGetNicAddress(device_id, &address, &cpu_id);
		if (status != GNI_RC_SUCCESS)
		{
			fprintf(stderr,"GNI_CdmGetNicAddress returned error %d: %s\n", status, gni_err_str[status]);
			PMI_Abort(-1,"GNI_CdmGetNicAddress failed");
		}
	}
	else {
		/*
		 * Get the ALPS device id from the PMI_GNI_DEV_ID environment
		 * variable.
		 */
		while ((token = strtok(p_ptr, ":")) != NULL) {
			alps_dev_id = atoi(token);
			if (alps_dev_id == device_id) {
				break;
			}
			p_ptr = NULL;
		}

		assert(alps_dev_id != -1);
		
		p_ptr = getenv("PMI_GNI_LOC_ADDR");
		assert(p_ptr != NULL);
		i = 0;

		/*
		 * Get the nic address for the ALPS device.
		 */
		while ((token = strtok(p_ptr, ":")) != NULL) {
			if (i == alps_dev_id) {
				alps_address = atoi(token);
				break;
			}
			p_ptr = NULL;
			++i;
		}

		assert(alps_address != -1);
		address = alps_address;
	}
	return address;
}


int main(int argc, char *argv[])
{
        int i, rc;
	char *device = NULL;
	char *path = NULL;
        char rank_env[RANK_LEN];
        char nprocs_env[NPROCS_LEN];
	char local_nprocs_env[NPROCS_LEN];
	struct stat buffer;
	PMI_BOOL initialized = PMI_FALSE;

	fmpj_home = getenv("FMPJ_HOME");

	if(fmpj_home == NULL)
	{
		printf("'FMPJ_HOME' must be set\n");
		exit(-1);
	}

	for(i=1;i<argc;i++)
	{
		if(strcmp(argv[i], "es.udc.gac.fastmpj.runtime.external.FMPJRun") != 0)
			continue;

		device = argv[i+1];
		break;
	}

	rc = PMI_Initialized(&initialized);

	if(rc != PMI_SUCCESS)
		PMI_Abort(rc, "PMI_Initialized failed");

	if (initialized == PMI_TRUE)
	{
		printf("PMI has been already initialized\n");
		exit(-1);
	}
	
	int spawned;
	rc = PMI_Init(&spawned);

	if (rc!=PMI_SUCCESS)
		PMI_Abort(rc,"PMI_Init failed");

	rc = PMI_Get_rank(&rank);
	
	if (rc!=PMI_SUCCESS)
		PMI_Abort(rc,"PMI_Get_rank failed");

	rc = PMI_Get_size(&nprocs);

	if (rc!=PMI_SUCCESS)
		PMI_Abort(rc,"PMI_Get_size failed");

	rc = PMI_Get_clique_size(&local_nprocs);

	if (rc!=PMI_SUCCESS)
		PMI_Abort(rc,"PMI_Get_clique_size failed");

        snprintf(rank_env, RANK_LEN, "%d", rank);
        snprintf(nprocs_env, NPROCS_LEN, "%d", nprocs);
        snprintf(local_nprocs_env, NPROCS_LEN, "%d", local_nprocs);

        rc = setenv("FMPJ_PMI_RANK", rank_env, 1);

        if(rc != 0)
        {
                perror("setenv");
                PMI_Abort(rc,"setenv failed");
        }

        rc = setenv("FMPJ_PMI_NPROCS", nprocs_env, 1);

        if(rc != 0)
        {
                perror("setenv");
                PMI_Abort(rc,"setenv failed");
        }

        rc = setenv("FMPJ_PMI_LOCAL_NPROCS", local_nprocs_env, 1);

        if(rc != 0)
        {
                perror("setenv");
                PMI_Abort(rc,"setenv failed");
        }

	if(strcmp(device,"smdev") != 0 && strcmp(device,"mpidev") != 0)
	{
		/*
		 * Get my hostname
		 */
		rc = gethostname(my_info.hostname, HOSTNAME_LEN);

		if(rc != 0)
			PMI_Abort(rc,"gethostname failed");

		if(strcmp(device,"ugnidev") == 0)
		{
			/* Device id is the minor number of the GNI NIC */
			my_info.nic_id = 0;
			/* Get my local GNI NIC address */
			my_info.nic_address = get_gni_nic_address(my_info.nic_id);
		}

	        peer_info = (peer_info_t*)malloc(nprocs*sizeof(peer_info_t));

        	if(peer_info == NULL)
			PMI_Abort(-1, "malloc for peer_info failed");

		/*
		* Gather up all of the remote ranks info
		* This also acts as a barrier to get all of the ranks to sync up.
		*/
		allgather(&my_info, peer_info, sizeof(peer_info_t));

                path = (char*)malloc(sizeof(char)*HOSTFILE_LEN);

		if(path == NULL)
			PMI_Abort(-1, "malloc for path failed");

		if(rank == 0)
		{
			/* Create temporary hostfile */
			rc = createTempHostFile(path, device);

			if(rc != 0)
				PMI_Abort(rc, "createTempHostFile failed");
		}

		/* Broadcast the hostfile */
		rc = PMI_Bcast(path, HOSTFILE_LEN);

		if (rc!=PMI_SUCCESS)
			PMI_Abort(rc,"PMI_Bcast failed");

		rc = setenv("FMPJ_PMI_HOSTFILE", path, 1);

	        if(rc != 0)
        	{
	                perror("setenv");
                	PMI_Abort(rc,"setenv failed");
        	}
		free(peer_info);
	        free(ivec_ptr);
	}

	int pid = fork();

        if(pid == 0){
		execvp(argv[1], argv+1);
		perror("execvp");
		exit(-1);
        }
	else if(pid == -1)
	{
		perror("pid");
		exit(-1);
	}

        int status;
        rc = waitpid(pid, &status, WUNTRACED);

        if(path != NULL)
        {
                if(rank == 0 && stat(path, &buffer) == 0)
                        unlink(path);

		free(path);
        }

        if(rc == -1)
                PMI_Abort(rc,"waitpid failed");

        if(WIFEXITED(status))
        {
		if(WEXITSTATUS(status) > 127)
	                PMI_Abort(WEXITSTATUS(status),"Process failed");

		rc = PMI_Finalize();

		if (rc!=PMI_SUCCESS)
			PMI_Abort(rc,"PMI_Finalize failed");

                exit(WEXITSTATUS(status));
        }

        if(WIFSIGNALED(status))
        {
                rc = WTERMSIG(status);
                PMI_Abort(rc,"Process terminated");
        }

        if(WIFSTOPPED(status))
        {
                rc = WSTOPSIG(status);
                PMI_Abort(rc,"Process stopped");
        }

	exit(rc);
}

