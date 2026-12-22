#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <ibvx.h>

int main(int argc,char *argv[])
{
	char hostname[128];

	if(IBV_Init(&argc,argv) == -1)
		exit(-1);

	int myRank = IBV_Rank();
	int size = IBV_Size();

	if(gethostname(hostname,128) != 0)
	{
		perror("gethostname");

		if(IBV_Finalize() == -1)
	                exit(-1);
	}

	printf("%s: Hello World from %d of %d\n",hostname,myRank,size);

	if(IBV_Finalize() == -1)
		exit(-1);

	return 0;
}
