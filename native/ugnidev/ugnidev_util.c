
#include "ugnidev_util.h"


ugnidev_error_t get_ptag(uint8_t *out_ptag)
{
	char *p_ptr;
	char *token;

	p_ptr = getenv("PMI_GNI_PTAG");
	if(p_ptr == NULL)
		ERROR(UGNIDEV_ERR_NOT_FOUND, "PMI_GNI_PTAG not found");

	token = strtok(p_ptr, ":");
	*out_ptag = (uint8_t) atoi(token);

	return UGNIDEV_OK;
}

ugnidev_error_t get_cookie(uint32_t *out_cookie)
{
	char *p_ptr;
	char *token;

	p_ptr = getenv("PMI_GNI_COOKIE");
	if(p_ptr == NULL)
		ERROR(UGNIDEV_ERR_NOT_FOUND, "PMI_GNI_COOKIE not found");

	token = strtok(p_ptr, ":");
	*out_cookie = (uint32_t) atoi(token);

	return UGNIDEV_OK;
}

ugnidev_error_t read_hostfile(const char *hostfile, uint32_t num_ranks, ugnidev_endpoint_t *peer_endpoints)
{
	ugnidev_error_t rc;
	FILE *f = NULL;
	char line[UGNIDEV_HOSTFILE_LINE_LENGTH];
	char *token;
	int nic_id, nic_address;
	int i = 0, len = 0;

	/* Hostfile format is nic_id:nic_address in rank order */

	/* Error check */
	if(hostfile == NULL || peer_endpoints == NULL)
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "Invalid input parameter value");

	if((f = fopen(hostfile,"r")) == NULL)
		ERROR(UGNIDEV_ERR_NOT_FOUND, "fopen returned error %d: %s (hostfile %s)", errno, strerror(errno), hostfile);

	while(fgets(line, UGNIDEV_HOSTFILE_LINE_LENGTH, f) != NULL)
	{
		if(line[0] != '#' && line[0] != ' ')
		{
			if(i >= num_ranks)
			{
				fclose(f);
				ERROR(UGNIDEV_ERR_INTERNAL, "Number of ranks (%u) doesn't match with number of lines (%d)", num_ranks, i);
			}

			len = strlen(line);

			if(line[len-1] == '\n')
				line[len-1] = '\0';
			else
			{
				fclose(f);
				ERROR(UGNIDEV_ERR_INTERNAL, "Hostfile line too long %d", len);
			}

			nic_id = -1;
			nic_address = -1;

			LOG_TRACE("Parsing line %u -> %s", i, line);

			if((token = strtok(line, ":")) == NULL)
				ERROR(UGNIDEV_ERR_INVALID_PARAM, "Parse error for NIC id at line %u", i);

			nic_id = atoi(token);
			
			if((token = strtok(NULL, ":")) == NULL)
				ERROR(UGNIDEV_ERR_INVALID_PARAM, "Parse error for NIC address at line %u", i);

			nic_address = atoi(token);

			if(nic_id == -1  || nic_address == -1)
				ERROR(UGNIDEV_ERR_INVALID_PARAM, "Parse error for NIC address at line %u", i);

			/* Initialize this endpoint */
			rc = ep_init(&(peer_endpoints[i]), i, nic_id, nic_address);
			if(rc != UGNIDEV_OK)
				return rc;

			LOG_TRACE("Info for rank %u: NIC id %u, NIC address %u", i, peer_endpoints[i].peer_nic_id, peer_endpoints[i].peer_nic_addr);
			i++;
		}
	}
	fclose(f);

	return UGNIDEV_OK;
}

char* get_nic_str(gni_nic_device_t nic_device)
{
	switch(nic_device)
	{
		case GNI_DEVICE_GEMINI: return "GNI GEMINI";
		case GNI_DEVICE_ARIES: return "GNI ARIES";
		case GNI_DEVICE_PISCES: return "GNI PISCES";
	}
	return "GNI UNKNOWN";
}

char* get_msg_type_str(ugnidev_msg_type_t msg_type)
{
	switch(msg_type)
	{
		case UGNIDEV_MSG_SELF_SEND: 		return "MSG_SELF_SEND";
		case UGNIDEV_MSG_EAGER_FMA_SMSG:	return "MSG_EAGER_FMA_SMSG";
		case UGNIDEV_MSG_EAGER_GET_INIT:	return "MSG_EAGER_GET_INIT";
		case UGNIDEV_MSG_EAGER_GET_END:		return "MSG_EAGER_GET_END";
		case UGNIDEV_MSG_EAGER_PUT_INIT:	return "MSG_EAGER_PUT_INIT";
		case UGNIDEV_MSG_EAGER_PUT_CTS:		return "MSG_EAGER_PUT_CTS";
		case UGNIDEV_MSG_EAGER_PUT_END:		return "MSG_EAGER_PUT_END";
		case UGNIDEV_MSG_RNDZV_GET_INIT:	return "MSG_RNDZV_GET_INIT";
		case UGNIDEV_MSG_RNDZV_GET_END:		return "MSG_RNDZV_GET_END";
		case UGNIDEV_MSG_RNDZV_PUT_INIT:	return "MSG_RNDZV_PUT_INIT";
		case UGNIDEV_MSG_RNDZV_PUT_CTS:		return "MSG_RNDZV_PUT_CTS";
		case UGNIDEV_MSG_RNDZV_PUT_RTR:		return "MSG_RNDZV_PUT_RTR";
		case UGNIDEV_MSG_RNDZV_PUT_END:		return "MSG_RNDZV_PUT_END";
	}
	return "MSG_UNKNOWN";
}

char* get_req_state_str(ugnidev_req_state_t state)
{
	switch(state)
	{
		case UGNIDEV_REQ_STATE_COMPLETED:	return "COMPLETED";
		case UGNIDEV_REQ_STATE_POSTED:		return "POSTED";
		case UGNIDEV_REQ_STATE_MATCHED:		return "MATCHED";
		case UGNIDEV_REQ_STATE_UNEXP:		return "UNEXP";
	}
	return "UNKNOWN";
}

char* get_req_type_str(ugnidev_req_type_t type)
{
	switch(type)
	{
		case UGNIDEV_REQ_SEND: return "REQ_SEND";
		case UGNIDEV_REQ_RECV: return "REQ_RECV";
	}
	return "UNKNOWN";
}

ugnidev_error_t register_mem(gni_nic_handle_t nic_hndl, void *addr, size_t len, gni_cq_handle_t dst_cq_hndl, uint32_t flags, gni_mem_handle_t *mem_hndl)
{
	gni_return_t rc_gni;

	rc_gni = GNI_MemRegister(nic_hndl, (uint64_t) addr, len, dst_cq_hndl, flags, -1, mem_hndl);

	if (rc_gni == GNI_RC_SUCCESS)
		return UGNIDEV_OK;

	if (rc_gni == GNI_RC_ERROR_RESOURCE)
		return UGNIDEV_ERR_OUT_OF_RESOURCE;

	ERROR(UGNIDEV_ERR_GNI, "GNI_MemRegister returned error %d: %s", rc_gni, gni_err_str[rc_gni]);
}

ugnidev_error_t deregister_mem(gni_nic_handle_t nic_hndl, gni_mem_handle_t *mem_hndl)
{
	gni_return_t rc_gni;

	rc_gni = GNI_MemDeregister(nic_hndl, mem_hndl);

	if (rc_gni != GNI_RC_SUCCESS)
		ERROR(UGNIDEV_ERR_GNI, "GNI_MemDeregister returned error %d: %s", rc_gni, gni_err_str[rc_gni]);

	return UGNIDEV_OK;
}

bool is_aligned(const void *addr, size_t alignment)
{
	bool result = ((uintptr_t)addr % alignment == 0)? true : false;
	return result;
}

bool is_multiple(uint32_t number, uint32_t multiple)
{
	bool result = (number % multiple == 0)? true : false;
	return result;
}

uint32_t check_env_uint32_var(const char* env_var, uint32_t def_value, uint32_t min_value, uint32_t max_value)
{
	char *env = NULL;
	char *end = NULL;
	long sl;
	uint32_t value;

	env = getenv(env_var);

	if(env == NULL)
		value = def_value;
	else
	{
		sl = strtol(env, &end, 10); 

		if (end == env || *end != '\0' || errno == ERANGE)
	  		/* ERROR*/
			value = def_value;
		else
			value = (uint32_t) sl;
	}

	if(value < min_value || value > max_value)
		value = def_value;

	return value;
}

int32_t check_env_int32_var(const char* env_var, int32_t def_value, int32_t min_value, int32_t max_value)
{
	char *env = NULL;
	char *end = NULL;
	long sl;
	int32_t value;

	env = getenv(env_var);

	if(env == NULL)
		value = def_value;
	else
	{
		sl = strtol(env, &end, 10); 

		if (end == env || *end != '\0' || errno == ERANGE)
	  		/* ERROR*/
			value = def_value;
		else
			value = (int32_t) sl;
	}

	if(value < min_value || value > max_value)
		value = def_value;

	return value;
}

bool check_env_bool_var(const char* env_var, bool def_value)
{
	char *env = NULL;
	char *end = NULL;
	long sl;
	bool value;

	env = getenv(env_var);

	if(env == NULL)
		value = def_value;
	else
	{
		sl = strtol(env, &end, 10); 

		if (end == env || *end != '\0' || errno == ERANGE)
	  		/* ERROR*/
			value = def_value;
		else
			value = (sl == 0)? false : true;
	}

	return value;
}

ugnidev_error_t get_max_reg(int32_t used, uint32_t local_num_ranks, uint32_t nic_id, uint8_t ptag, int32_t *mem_reg_max)
{
	gni_return_t rc_gni;
	gni_job_res_desc_t res_des;

	*mem_reg_max = check_env_int32_var(UGNIDEV_MAX_MEM_REG_VAR_NAME, UGNIDEV_MAX_MEM_REG, INT32_MIN, INT32_MAX);

	if(*mem_reg_max > 0 || *mem_reg_max == -1)
		return UGNIDEV_OK;

	rc_gni = GNI_GetJobResInfo(nic_id, ptag, GNI_JOB_RES_MDD, &res_des);

	if (rc_gni == GNI_RC_SUCCESS)
	{
		*mem_reg_max = (res_des.limit - res_des.used) / local_num_ranks;
		LOG_INFO("res_des.limit %llu, res_des.used %llu", res_des.limit, res_des.used);
	}
	else
		/* No way to determine the maximum registration count */
		*mem_reg_max = (3680 - (used*local_num_ranks)) / local_num_ranks;

	return UGNIDEV_OK;
}

