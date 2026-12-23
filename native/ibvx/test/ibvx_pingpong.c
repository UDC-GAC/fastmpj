#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <float.h>
#include <getopt.h>
#include <unistd.h>
#include <ibvx.h>
#include <sys/time.h>

#define INCR_SIZE	2
#define TAG		1000
#define CONTEXT		2000
#define MIN_SIZE	1
#define MAX_SIZE	4194304

int start_len = MIN_SIZE;
int end_len = MAX_SIZE;
int samples = 1000;
int warmup_iters = 10000;

void getOpts(int argc,char **argv);
void usage();
	
double getTime()
{
        double tstamp;
        struct timeval tv;

        if (gettimeofday(&tv, NULL))
        {
                perror("gettimeofday");
                exit(-1);
        }
        tstamp = (tv.tv_sec * 1000000) + tv.tv_usec;
 
 	/* In microseconds */
        return tstamp;
}

void print(int size,double time)
{
	if(size == start_len)
		printf("bytes\t\tT(usec)\t\tBw(Mbytes/sec)\n");

	printf("%d\t\t%4.2f\t\t%13.2f\n",size,time,(double)((size)/time));
}

int main(int argc,char **argv)
{
	int size;
	char *buffer = NULL;
	double time;
	double startTime;
	double endTime;
	int myRank;
	int nprocs;
	int i,j;
	ibv_status_t status;
	
	if(IBV_Init(&argc,argv) == -1)
		exit(-1);

	getOpts(argc,argv);
        size = start_len;
        buffer = (char *)malloc(end_len);

	myRank = IBV_Rank();
	nprocs = IBV_Size();

	if(nprocs!=2)
	{
		printf("Pingpong benchmark is only valid for 2 processes\n");
 		if(IBV_Finalize() == -1)
                	exit(-1);

		exit(-1);
	}

	if(myRank == 0)
		printf("IBVX PingPong\n----------------------------------------------\n");

	//WARMUP loop
	if(myRank==0)
	{
		for(i=0;i<warmup_iters;i++)
		{
			IBV_Send(buffer,size,1,TAG,CONTEXT);
			IBV_Recv(buffer,size,1,TAG,CONTEXT,&status);
		}
	}
	else if(myRank==1)
	{
		for(i=0;i<warmup_iters;i++)
		{
			IBV_Recv(buffer,size,0,TAG,CONTEXT,&status);
			IBV_Send(buffer,size,0,TAG,CONTEXT);
		}
	}

	for(size=start_len;size<=end_len;size*=INCR_SIZE)
	{
		IBV_Barrier();

		if(myRank==0)
		{
			startTime = getTime();
			for(j=0;j<samples;j++)
			{
				IBV_Send(buffer,size,1,TAG,CONTEXT);
				IBV_Recv(buffer,size,1,TAG,CONTEXT,&status);
			}
			endTime = getTime();
		}
		else if(myRank == 1)
		{
			startTime = getTime();
			for(j=0;j<samples;j++)
			{
				IBV_Recv(buffer,size,0,TAG,CONTEXT,&status);
				IBV_Send(buffer,size,0,TAG,CONTEXT);
			}
			endTime = getTime();
		}
		time = (double)((endTime - startTime)/samples)/2.0;
		
		if(myRank == 0)
			print(size,time);
	}

	if(myRank == 0)
		printf("\n*************** TEST COMPLETED ***************\n");

	if(IBV_Finalize() == -1)
		exit(-1);

	return 0;
}

void getOpts(int argc,char **argv)
{
	int c;

	while ((c = getopt(argc, argv, "S:E:N:W:h")) != -1)
	{
		switch(c) 
		{
  			case 'S':
    				start_len = atoi(optarg);
    				break;
  			case 'E':
    				end_len = atoi(optarg);
    				if (end_len > MAX_SIZE) 	
				{
	      				fprintf(stderr, "end_len too large, max is %d\n", MAX_SIZE);
      					exit(1);
    				}
    				break;
  			case 'N':
   				samples = atoi(optarg);
    				break;
  			case 'W':
    				warmup_iters = atoi(optarg);
  				break;
  			case 'h':
  			default:
    				usage();
    				exit(1);
  		}
	}
}

void usage()
{
  	fprintf(stderr, "Usage: ibvx_pingpong [options]\n");
  	fprintf(stderr, "-S start_len - starting length [%d]\n", MIN_SIZE);
	fprintf(stderr, "-E end_len - ending length [%d]\n", MAX_SIZE);
	fprintf(stderr, "-N iterations - iterations per length [%d]\n", samples);
  	fprintf(stderr, "-W warmup - number of warmup iterations [%d]\n", warmup_iters);
  	fprintf(stderr, "-h - help\n");
}
