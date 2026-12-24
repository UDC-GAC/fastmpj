#include "utils.h"
#include <time.h>

extern uint16_t nprocs;
extern uint16_t rank;
extern int rndv_threshold;
extern int init_port;
extern int ibvx_init;
extern int ibvx_rcache;
extern int ibvx_connect_timeout;
extern char *TCP_INIT;
extern char *TCP_INIT_V1;
extern char *TCP_INIT_V2;
extern char *TCP_INIT_V3;
extern char *RDMA_CM_INIT;
extern int print_rdma_device_info;
extern int ib_port;
extern int ib_port_mtu;
extern int ib_port_gid_index;
extern int *ports;
extern char **process;
extern int buffers_send_num;
extern int buffers_recv_num;
extern int buffers_recv_min;
extern int buffers_recv_max;
extern int memory_budget_mb;
extern int rcache_limit_mb;
extern int buffers_control_num;
extern int max_nsend_wr;
extern int max_nrecv_wr;
extern int16_t max_inline_data_value;
extern char *rdma_device_name;
extern int errno;

/*
 * A client connects to the first address of the name that accepts the connection. A name may resolve to an IPv6 address first while the server listens on
 * IPv4 (or the other way round), so an address that refuses the connection or does not answer is left for the next one; the server may also not be there
 * yet, so if one of them did, all are tried again until ibvx_connect_timeout seconds have passed. If no address can be used at all (no route, invalid), it fails at once.
 * The time between attempts grows with the time that has passed: a short wait is not made much longer, and in a long one the server that is not there yet
 * does not get many attempts from each of its clients.
 */
static int connectTCP(struct addrinfo *res,char *server,char *service)
{
	struct addrinfo *p;
	struct timespec start, now;
	int sock_fd;
	int c = 1;
	int retry;
	int e = 0;
	double elapsed, pause;

	clock_gettime(CLOCK_MONOTONIC,&start);

	for(;;)
	{
		retry = 0;

		for(p = res;p != NULL; p = p->ai_next)
		{
			if((sock_fd=socket(p->ai_family, p->ai_socktype, p->ai_protocol)) == -1)
			{
				e = errno;
				continue;
			}

			if(setsockopt(sock_fd,SOL_SOCKET,SO_REUSEADDR,&c,sizeof(c)) == -1)
			{
				perror("createSocketTCP(): setsockopt");
				close(sock_fd);
				return -1;
			}

			if(connect(sock_fd,p->ai_addr,p->ai_addrlen) == 0)
				return sock_fd;

			e = errno;
			close(sock_fd);

			if(e == ECONNREFUSED || e == ETIMEDOUT)
				retry = 1;

			#ifdef DEBUG_SOCK
			fprintf(stderr,"Rank %u->createSocketTCP(): connect to an address of %s:%s failed: %s\n", rank,server,service,strerror(e));
			#endif
		}

		if(!retry)
			break;

		clock_gettime(CLOCK_MONOTONIC,&now);

		elapsed = (now.tv_sec - start.tv_sec) + (now.tv_nsec - start.tv_nsec) / 1e9;

		if(elapsed >= ibvx_connect_timeout)
		{
			fprintf(stderr,"Rank %u->createSocketTCP(): Error: %s:%s did not accept the connection in %d seconds (IBVX_CONNECT_TIMEOUT): %s\n", rank,server,service,ibvx_connect_timeout,strerror(e));
			return -1;
		}

		pause = elapsed * 1e6 / 8;
		usleep(pause < CONNECT_RETRY_MIN_US ? CONNECT_RETRY_MIN_US : pause > CONNECT_RETRY_MAX_US ? CONNECT_RETRY_MAX_US : (useconds_t)pause);
	}

	fprintf(stderr,"Rank %u->createSocketTCP(): Error: unable to connect to %s:%s: %s\n", rank,server,service,strerror(e));
	return -1;
}

int createSocketTCP(char *server,int port,int passive)
{
	int sock_fd;
	int c = 1;
	struct addrinfo hints, *res = NULL, *p = NULL;
	char service[10];
	int err;
	char ipstr6[INET6_ADDRSTRLEN];
        char ipstr[INET_ADDRSTRLEN];
	void *addr;
	struct sockaddr_in *ipv4;
	struct sockaddr_in6 *ipv6;

	snprintf(service,10,"%u",port);
	memset(&hints, 0, sizeof(hints));

	hints.ai_socktype = SOCK_STREAM;
	hints.ai_family = AF_UNSPEC;	// don't care IPv4 or IPv6

	if(passive == 1)
		hints.ai_flags = AI_PASSIVE;     // fill in my IP for me

	if ((err = getaddrinfo(server, service, &hints, &res)) != 0)
	{
        	fprintf(stderr,"Rank %u->createSocketTCP(passive %d): getaddrinfo: Error resolving %s, error code %d (%s)\n", rank,passive,server,err,gai_strerror(err));
           	return -1;
	}

	if(res == NULL)
	{
		fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: getaddrinfo returned NULL linked list\n", rank,passive);
		return -1;
	}

	if(passive != 1)
	{
		sock_fd = connectTCP(res,server,service);
		freeaddrinfo(res);
		return sock_fd;
	}

	for(p = res;p != NULL; p = p->ai_next)
	{
		if (p->ai_family == AF_INET)
		{
			ipv4 = (struct sockaddr_in *)p->ai_addr;
	                addr = &(ipv4->sin_addr);
                	inet_ntop(p->ai_family, addr, ipstr, sizeof ipstr);
			#ifdef DEBUG_SOCK
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Hostname %s resolved to %s (IPv4)\n", rank,passive,server,ipstr);
			#endif
		}
		else if (p->ai_family == AF_INET6)
		{
			ipv6 = (struct sockaddr_in6 *)p->ai_addr;
			addr = &(ipv6->sin6_addr);
			inet_ntop(p->ai_family, addr, ipstr6, sizeof ipstr6);
			#ifdef DEBUG_SOCK
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Hostname %s resolved to %s (IPv6)\n", rank,passive,server,ipstr6);
			#endif
		}
		else 
		{
			fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: getaddrinfo returned invalid AF_INET type: %d\n", rank,passive,res->ai_family);
			freeaddrinfo(res);
			return -1;
		}

        	/* Create a TCP socket */
	        if((sock_fd=socket(p->ai_family, p->ai_socktype, p->ai_protocol)) == -1)
        	{
			#ifdef DEBUG_SOCK
                	perror("createSocketTCP(): socket");
			#endif
	                continue;
        	}

		if(setsockopt(sock_fd,SOL_SOCKET,SO_REUSEADDR,&c,sizeof(c)) == -1)
	        {
        	       	perror("createSocketTCP(): setsockopt");
			close(sock_fd);
			freeaddrinfo(res);
	        	return -1;
		}

		if (bind(sock_fd,p->ai_addr, p->ai_addrlen) == -1)
        	{
			#ifdef DEBUG_SOCK
			perror("createSocketTCP(): bind"); 
			#endif
			close(sock_fd);
			continue;
        	}
		break;
	}

	if(p == NULL)
        {
		fprintf(stderr,"Rank %u->createSocketTCP(passive %d): Error: unable to create socket on %s:%s\n", rank,passive,server,service);
		freeaddrinfo(res);
		return -1;
        }

	#ifdef DEBUG_SOCK
	if(p->ai_family == AF_INET)
		fprintf(stderr,"Rank %u->createSocketTCP(): Listening on %s(%s):%s\n", rank,server,ipstr,service);
	if(p->ai_family == AF_INET6)
		fprintf(stderr,"Rank %u->createSocketTCP(): Listening on %s(%s):%s\n", rank,server,ipstr6,service);
	#endif

       	if (listen(sock_fd,SOMAXCONN) == -1)
       	{
		close(sock_fd);
		freeaddrinfo(res);
               	perror("createSocketTCP(): listen");
               	return -1;
       	}

	freeaddrinfo(res);

	#ifdef DEBUG_SOCK
	fprintf(stderr,"Rank %u->createSocketTCP(): ended\n", rank);
	#endif

	return sock_fd;
}

void checkEnvironment()
{
	char *env = NULL;
	int value = -1;

	env = getenv("IBVX_INIT");

	if(env)
		value = ConvertInitMethod2Number(env);
	else
		value = ibvx_init;

	if(value == IBVX_TCP_INIT_V1 || value == IBVX_TCP_INIT_V2)
	{
		if(rank == 0)
			fprintf(stderr,"Rank %u->WARNING: the init method %s was removed, and IBVX uses TCP instead. Set IBVX_INIT=TCP to avoid this warning\n",rank,ConvertNumber2InitMethod(value));

		value = IBVX_TCP_INIT;
	}

	if(value != IBVX_TCP_INIT && value != IBVX_RDMA_CM_INIT)
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_INIT method specified. It was changed to default value: %s\n",rank,ConvertNumber2InitMethod(IBVX_INIT_DEFAULT));
                value = IBVX_INIT_DEFAULT;
        }
	ibvx_init = value;

        value = -1;
	env = getenv("IBVX_INIT_PORT");

	if(env)
		value = atoi(env);
	else
		value = init_port;

	if(value < 1024 || value > 64000)
	{
                fprintf(stderr,"Rank %u->Invalid IBVX_INIT_PORT specified: %d. It was changed to default value: %d\n",rank,value,IBVX_INIT_PORT_DEFAULT);
		value = IBVX_INIT_PORT_DEFAULT;
	}
	init_port = value;

	value = -1;
        env = getenv("IBVX_RDMA_DEVICE");

        if(env)
		rdma_device_name = strdup(env);

	value = 0;
        env = getenv("IBVX_PRINT_RDMA_DEVICE_INFO");

        if(env)
                value = atoi(env);

        if(value == 1)
        	print_rdma_device_info = value;

        value = -1;
	env = getenv("IBVX_PORT");

	if(env)
		value = atoi(env);
	else
		value = ib_port;

	if(value <= 0)
	{
                fprintf(stderr,"Rank %u->Invalid IBVX_PORT specified: %d. It was changed to default value: %d\n",rank,value,IBVX_PORT_DEFAULT);
		value = IBVX_PORT_DEFAULT;
	}
	ib_port = value;

	value = -1;
	env = getenv("IBVX_PORT_MTU");

	if(env)
		value = atoi(env);
	else
		value = ib_port_mtu;

	if(value != 256 && value != 512 && value != 1024 && value != 2048 && value != 4096)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_PORT_MTU specified: %d. It was changed to default value: %d\n",rank,value,IBVX_PORT_MTU_DEFAULT);
		value = IBVX_PORT_MTU_DEFAULT;
        }
	ib_port_mtu = value;

	value = -1;
        env = getenv("IBVX_PORT_GID_INDEX");

        if(env)
                value = atoi(env);
        else
                value = ib_port_gid_index;

        if(value < 0)
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_PORT_GID_INDEX specified: %d. It was changed to default value: %d\n",rank,value,IBVX_PORT_GID_INDEX_DEFAULT);
                value = IBVX_PORT_GID_INDEX_DEFAULT;
        }
        ib_port_gid_index = value;

	value = -1;
	env = getenv("IBVX_RNDV_THRESHOLD");

        if(env)
                value = atoi(env);
	else
		value = rndv_threshold;

	if(value <=0)
	{
                fprintf(stderr,"Rank %u->Invalid IBVX_RNDV_THRESHOLD specified: %d. It was changed to default value: %d\n",rank,value,IBVX_RNDV_THRESHOLD_DEFAULT);
                value = IBVX_RNDV_THRESHOLD_DEFAULT;
	}
        else if(value < IBVX_RNDV_THRESHOLD_MIN)
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_RNDV_THRESHOLD specified: %d. It was changed to the minimum value: %d\n",rank,value,IBVX_RNDV_THRESHOLD_MIN);
        	value = IBVX_RNDV_THRESHOLD_MIN;
        }
        else if(value > IBVX_RNDV_THRESHOLD_MAX)
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_RNDV_THRESHOLD specified: %d. It was changed to the maximum value: %d\n",rank,value,IBVX_RNDV_THRESHOLD_MAX);
        	value = IBVX_RNDV_THRESHOLD_MAX;
        }
        rndv_threshold = value;

	value = -1;
	env = getenv("IBVX_RCACHE");

        if(env)
                value = atoi(env);
	else
		value = ibvx_rcache;

	if(value != 1)
                value = 0;

        ibvx_rcache = value;

	value = -1;
        env = getenv("IBVX_INLINE_DATA");

        if(env)
                value = atoi(env);
        else
                value = max_inline_data_value;

        max_inline_data_value = value;

	value = -1;
	env = getenv("IBVX_BUFFERS_SEND");

	if(env)
		value = atoi(env);
	else
		value = buffers_send_num;

        if(value < IBVX_BUFFERS_SEND_MIN || value > IBVX_BUFFERS_SEND_MAX)
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_BUFFERS_SEND specified: %d. It was changed to default value: %d\n",rank,value,IBVX_BUFFERS_SEND_DEFAULT);
		value = IBVX_BUFFERS_SEND_DEFAULT;
        }
        buffers_send_num = value;

	value = -1;
	env = getenv("IBVX_BUFFERS_RECV");

        if(env)
                value = atoi(env);
	else
		value = buffers_recv_num;

	if(value != IBVX_BUFFERS_RECV_AUTO && (value < IBVX_BUFFERS_RECV_LIMIT_MIN || value > IBVX_BUFFERS_RECV_LIMIT_MAX))
        {
                fprintf(stderr,"Rank %u->Invalid IBVX_BUFFERS_RECV specified: %d. It was changed to automatic (0)\n",rank,value);
                value = IBVX_BUFFERS_RECV_AUTO;
        }
	buffers_recv_num = value;

	value = -1;
	env = getenv("IBVX_BUFFERS_RECV_MIN");

	if(env)
		value = atoi(env);
	else
		value = buffers_recv_min;

	if(value < IBVX_BUFFERS_RECV_LIMIT_MIN || value > IBVX_BUFFERS_RECV_LIMIT_MAX)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_BUFFERS_RECV_MIN specified: %d. It was changed to default value: %d\n",rank,value,IBVX_BUFFERS_RECV_MIN_DEFAULT);
		value = IBVX_BUFFERS_RECV_MIN_DEFAULT;
	}
	buffers_recv_min = value;

	value = -1;
	env = getenv("IBVX_BUFFERS_RECV_MAX");

	if(env)
		value = atoi(env);
	else
		value = buffers_recv_max;

	if(value > IBVX_BUFFERS_RECV_LIMIT_MAX || value < IBVX_BUFFERS_RECV_LIMIT_MIN)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_BUFFERS_RECV_MAX specified: %d. It was changed to default value: %d\n",rank,value,IBVX_BUFFERS_RECV_MAX_DEFAULT);
		value = IBVX_BUFFERS_RECV_MAX_DEFAULT;
	}

	if(value < buffers_recv_min)
	{
		fprintf(stderr,"Rank %u->IBVX_BUFFERS_RECV_MAX (%d) is below IBVX_BUFFERS_RECV_MIN. It was changed to %d\n",rank,value,buffers_recv_min);
		value = buffers_recv_min;
	}
	buffers_recv_max = value;

	value = -1;
	env = getenv("IBVX_BUFFERS_CONTROL");

	if(env)
		value = atoi(env);
	else
		value = buffers_control_num;

	if(value != 0 && (value < IBVX_BUFFERS_CONTROL_MIN || value > IBVX_BUFFERS_CONTROL_MAX))
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_BUFFERS_CONTROL specified: %d. It was changed to default value: %d\n",rank,value,IBVX_BUFFERS_CONTROL_DEFAULT);
		value = IBVX_BUFFERS_CONTROL_DEFAULT;
	}
	buffers_control_num = value;

	value = -1;
	env = getenv("IBVX_RCACHE_LIMIT");

	if(env)
		value = atoi(env);
	else
		value = rcache_limit_mb;

	if(value < IBVX_RCACHE_LIMIT_MIN || value > IBVX_RCACHE_LIMIT_MAX)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_RCACHE_LIMIT specified: %d. It was changed to default value: %d\n",rank,value,IBVX_RCACHE_LIMIT_DEFAULT);
		value = IBVX_RCACHE_LIMIT_DEFAULT;
	}
	rcache_limit_mb = value;

	value = -1;
	env = getenv("IBVX_MEMORY_BUDGET");

	if(env)
		value = atoi(env);
	else
		value = memory_budget_mb;

	if(value < IBVX_MEMORY_BUDGET_MIN || value > IBVX_MEMORY_BUDGET_MAX)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_MEMORY_BUDGET specified: %d. It was changed to default value: %d\n",rank,value,IBVX_MEMORY_BUDGET_DEFAULT);
		value = IBVX_MEMORY_BUDGET_DEFAULT;
	}
	memory_budget_mb = value;

	value = -1;
	env = getenv("IBVX_CONNECT_TIMEOUT");

	if(env)
		value = atoi(env);
	else
		value = ibvx_connect_timeout;

	if(value < IBVX_CONNECT_TIMEOUT_MIN || value > IBVX_CONNECT_TIMEOUT_MAX)
	{
		fprintf(stderr,"Rank %u->Invalid IBVX_CONNECT_TIMEOUT specified: %d. It was changed to default value: %d\n",rank,value,IBVX_CONNECT_TIMEOUT_DEFAULT);
		value = IBVX_CONNECT_TIMEOUT_DEFAULT;
	}
	ibvx_connect_timeout = value;
}

int readConfigurationFile(const char *file)
{
	FILE *f = NULL;
	char * fileName = NULL;
	char *ibvxHome = getenv("IBVX_HOME");
	char line[MAX_ENV_VAR_LENGTH];
	char *variable;
	char *value;
	int len = 0;
	int intValue;

	if(ibvxHome)
	{
		fileName = (char*)malloc(strlen(ibvxHome)+strlen(file)+1);
		strcpy(fileName,ibvxHome);
		strcat(fileName,file);
		#ifdef DEBUG
		fprintf(stderr,"Rank %u->readConfigurationFile(): fileName is %s\n",rank,fileName);
		#endif

		if((f = fopen(fileName,"r")) == NULL)
		{
			fprintf(stderr,"Rank %u->WARNING: error reading IBVX configuration file (%s): %s\n",rank,fileName,strerror(errno));
			return 0;
		}

		while (fgets(line, MAX_ENV_VAR_LENGTH, f) != NULL)
		{
			if(line[0] != '#' && line[0] != ' ')
			{
				len = strlen(line);

				if(len+1 >= MAX_ENV_VAR_LENGTH) continue;

				if(line[len-1] == '\n')
	                                line[len-1] = '\0';

				variable = strtok(line,"=");
		
				if(line[0]!='\0' && variable == NULL)
				{
					fclose(f);
					fprintf(stderr,"Rank %u->readConfigurationFile(): Error reading configuration file %s: %s\n",rank,fileName,line);
			                return -1;
				}

				value = strtok(NULL,"=");

				if(value!=NULL)
				{
					if(strcmp(variable,"IBVX_INIT")==0)
					{
                                        	ibvx_init=ConvertInitMethod2Number(value);
						continue;
					}
					else if(strcmp(variable,"IBVX_RDMA_DEVICE")==0)
                                       	{
						if(strcmp(value,"default")!=0 && (rdma_device_name = strdup(value)) == NULL)
						{
							fclose(f);
							perror("readConfigurationFile(): strdup");
							return -1;
						}
						continue;
					}
                                }
				else
					continue;

				intValue = atoi(value);

				if(strcmp(variable,"IBVX_INIT_PORT")==0)
					init_port = intValue;
				else if(strcmp(variable,"IBVX_PRINT_RDMA_DEVICE_INFO")==0)
					print_rdma_device_info = intValue; 
				else if(strcmp(variable,"IBVX_PORT")==0)
					ib_port = intValue;
				else if(strcmp(line,"IBVX_PORT_MTU")==0)
                                        ib_port_mtu = intValue;
				else if(strcmp(line,"IBVX_PORT_GID_INDEX")==0)
                                        ib_port_gid_index = intValue;
				else if(strcmp(line,"IBVX_RNDV_THRESHOLD")==0)
                                        rndv_threshold = intValue;
				else if(strcmp(line,"IBVX_RCACHE")==0)
                                        ibvx_rcache = intValue;
				else if(strcmp(line,"IBVX_INLINE_DATA")==0)
                                        max_inline_data_value = intValue;
				else if(strcmp(line,"IBVX_BUFFERS_SEND")==0)
                                        buffers_send_num = intValue;
				else if(strcmp(line,"IBVX_BUFFERS_RECV")==0)
                                        buffers_recv_num = intValue;
				else if(strcmp(line,"IBVX_BUFFERS_RECV_MIN")==0)
					buffers_recv_min = intValue;
				else if(strcmp(line,"IBVX_BUFFERS_RECV_MAX")==0)
					buffers_recv_max = intValue;
				else if(strcmp(line,"IBVX_BUFFERS_CONTROL")==0)
					buffers_control_num = intValue;
				else if(strcmp(line,"IBVX_RCACHE_LIMIT")==0)
					rcache_limit_mb = intValue;
				else if(strcmp(line,"IBVX_MEMORY_BUDGET")==0)
					memory_budget_mb = intValue;
				else if(strcmp(line,"IBVX_CONNECT_TIMEOUT")==0)
					ibvx_connect_timeout = intValue;
				else if(strcmp(line,"IBVX_MAX_SEND_WR")==0)
					max_nsend_wr = intValue;
				else if(strcmp(line,"IBVX_MAX_RECV_WR")==0)
					max_nrecv_wr = intValue;
			}
		} 
		fclose(f);
	}
	else
	{
		fprintf(stderr,"Rank %u->readConfigurationFile(): Error, IBVX_HOME environment variable must be set\n",rank);
		return -1;
	}

	#ifdef DEBUG
        fprintf(stderr,"Rank %u->readConfigurationFile(): ended\n",rank);
        #endif

	return 0;
}

int readMachineFile(const char *fileName)
{
	FILE *f = NULL;
	char line[MAX_HOSTNAME_LENGTH];
	int countPort = init_port;
	int i = 0;
	int len = 0;

	#ifdef DEBUG
	fprintf(stderr,"Rank %u->readMachineFile(): fileName is %s\n",rank,fileName);
	#endif

	if((f = fopen(fileName,"r")) == NULL)
	{
		fprintf(stderr,"Rank %u->readMachineFile(): machines file %s not found! : ",rank,fileName);
		perror("fopen");
		return -1;
	}

        if((ports=(int *)calloc(nprocs,sizeof(int))) == NULL)
        {
                perror("readMachineFile(): calloc");
                return -1;
        }

        if((process=(char**)calloc(nprocs,sizeof(char*))) == NULL)
        {
                perror("readMachineFile(): calloc");
                return -1;
        }

	while(fgets(line, MAX_HOSTNAME_LENGTH, f) != NULL)
	{
		if(line[0] != '#' && line[0] != ' ')
		{
			if(i>=nprocs)
			{
				fclose(f);
				fprintf(stderr,"Rank %u->readMachineFile(): Error reading machines file %s. The number of processes (%u) doesn't match with machines file lines\n",rank,fileName,nprocs);
                               	return -1;
			}

			len = strlen(line);

			if(line[len-1] == '\n')
				line[len-1] = '\0';
			else
			{
				fclose(f);
                                fprintf(stderr,"Rank %u->readMachineFile(): Error reading machines file %s. Hostname too long: %s\n",rank,fileName,line);
                                return -1;
			}

			if((process[i] = strdup(line)) == NULL)
			{
				fclose(f);
				perror("readMachineFile(): strdup");
				return -1;
			}

			#ifdef DEBUG
			fprintf(stderr,"Rank %u->readMachineFile(): process[%d]=%s\n",rank,i,process[i]);
			#endif

			ports[i] = countPort++;
			i++;
		}
	}
	fclose(f);

	return 0;
}

void printConfiguration()
{
	if(rank==0)
	{
		char *init = NULL;

		if((init = ConvertNumber2InitMethod(ibvx_init)) == NULL)
			fprintf(stderr,"Rank %u->IBVX_INIT: invalid!\n",rank);			
		else
			fprintf(stderr,"Rank %u->IBVX_INIT: %s\n",rank,init);

		fprintf(stderr,"Rank %u->IBVX_INIT_PORT: %d\n",rank,init_port);
		fprintf(stderr,"Rank %u->IBVX_RDMA_DEVICE: %s\n",rank,rdma_device_name);
		fprintf(stderr,"Rank %u->IBVX_PRINT_RDMA_DEVICE_INFO: %d\n",rank,print_rdma_device_info);
	  	fprintf(stderr,"Rank %u->IBVX_PORT: %d\n",rank,ib_port);
        	fprintf(stderr,"Rank %u->IBVX_PORT_MTU: %d\n",rank,ib_port_mtu);
        	fprintf(stderr,"Rank %u->IBVX_PORT_GID_INDEX: %d\n",rank,ib_port_gid_index);
	        fprintf(stderr,"Rank %u->IBVX_RNDV_THRESHOLD: %d\n",rank,rndv_threshold);
	        fprintf(stderr,"Rank %u->IBVX_RCACHE: %d\n",rank,ibvx_rcache);
        	fprintf(stderr,"Rank %u->IBVX_BUFFERS_SEND: %d\n",rank,buffers_send_num);
	        fprintf(stderr,"Rank %u->IBVX_BUFFERS_RECV: %d\n",rank,buffers_recv_num);
	        fprintf(stderr,"Rank %u->IBVX_BUFFERS_RECV_MIN: %d\n",rank,buffers_recv_min);
	        fprintf(stderr,"Rank %u->IBVX_BUFFERS_RECV_MAX: %d\n",rank,buffers_recv_max);
	        fprintf(stderr,"Rank %u->IBVX_RCACHE_LIMIT: %d\n",rank,rcache_limit_mb);
	        fprintf(stderr,"Rank %u->IBVX_MEMORY_BUDGET: %d\n",rank,memory_budget_mb);
	        fprintf(stderr,"Rank %u->IBVX_BUFFERS_CONTROL: %d\n",rank,buffers_control_num);
		fprintf(stderr,"Rank %u->IBVX_CONNECT_TIMEOUT: %d\n",rank,ibvx_connect_timeout);
		fprintf(stderr,"Rank %u->IBVX_MAX_SEND_WR: %d\n",rank,max_nsend_wr);
		fprintf(stderr,"Rank %u->IBVX_MAX_RECV_WR: %d\n",rank,max_nrecv_wr);
		fprintf(stderr,"Rank %u->IBVX_MAX_INLINE_DATA: %d\n",rank,max_inline_data_value);
	}
}

double dclock_usec()
{
	double tstamp;
        struct timeval tv;

        if (gettimeofday(&tv, NULL))
        {
                perror("gettimeofday");
                exit(-1);
        }
        tstamp = (tv.tv_sec * 1.0e6) + tv.tv_usec;
 
 	/* In microseconds */
        return tstamp;
}

double dclock_sec()
{
	double tstamp;
        struct timeval tv;

        if (gettimeofday(&tv, NULL))
        {
                perror("gettimeofday");
                exit(-1);
        }
        tstamp = (tv.tv_sec + tv.tv_usec*1.0e-6);
 
 	/* In seconds */
        return tstamp;
}

int ConvertInitMethod2Number(char *init)
{
	if(strcmp(init,TCP_INIT_V1)==0)
		return IBVX_TCP_INIT_V1;

	if(strcmp(init,TCP_INIT_V2)==0)
		return IBVX_TCP_INIT_V2;

	if(strcmp(init,TCP_INIT)==0 || strcmp(init,TCP_INIT_V3)==0)
		return IBVX_TCP_INIT;

	if(strcmp(init,RDMA_CM_INIT)==0)
                return IBVX_RDMA_CM_INIT;

        return -1;
}

char* ConvertNumber2InitMethod(int init)
{
	if(init == IBVX_TCP_INIT_V1)
		return "TCP_V1";

	if(init == IBVX_TCP_INIT_V2)
		return "TCP_V2";

	if(init == IBVX_TCP_INIT)
		return "TCP";

	if(init == IBVX_RDMA_CM_INIT)
		return "RDMA_CM";

        return NULL;
}

int SearchRDMASocket(IBV_RDMA_CM_Conn_Data *data, struct rdma_cm_id *socket, int rank)
{
        int j;

        for(j=0;j<rank;j++)
        {
                if(data[j].socket == socket)
                        return j;
        }
        fprintf(stderr,"Rank %u->RDMA_CM_SearchSocket(): RDMA Socket not found!!\n",rank);
        return -1;
}

/*
 * Receive buffers for each peer: what is left of the memory budget after the send pool, shared among the peers, rounded down and kept between the
 * minimum and the maximum (the minimum wins if the budget is not enough: a pool smaller than that can stall the peers).
 */
int ComputeRecvBuffers(uint64_t budgetBytes,int sendBuffers,uint32_t slotBytes,int peers,int minBuffers,int maxBuffers)
{
	uint64_t send = (uint64_t)sendBuffers * slotBytes;
	uint64_t fit;

	if(maxBuffers < minBuffers)
		maxBuffers = minBuffers;

	if(peers <= 0)
		return maxBuffers;

	if(budgetBytes <= send)
		return minBuffers;

	fit = (budgetBytes - send) / ((uint64_t)peers * slotBytes);

	if(fit < (uint64_t)minBuffers)
		return minBuffers;

	return fit > (uint64_t)maxBuffers ? maxBuffers : (int)fit;
}
