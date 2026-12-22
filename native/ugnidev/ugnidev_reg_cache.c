
#include "ugnidev_reg_cache.h"


int32_t	mem_reg_send_max;		/* Maximum number of concurrent memory registrations (for send operations) */
int32_t	mem_reg_recv_max;		/* Maximum number of concurrent memory registrations (for recv operations) */
int32_t	mem_reg_send_count;		/* Counter for memory registrations (for send operations) */
int32_t	mem_reg_recv_count;		/* Counter for memory registrations (for recv operations) */
ugnidev_reg_cache_t free_reg_cache_pool;


static inline bool empty_reg_cache_pool()
{
	bool result = (free_reg_cache_pool.first == NULL)? true : false;
	return result;
}

static inline ugnidev_error_t insert_new_buf()
{
        ugnidev_msg_buf_t *new = NULL;

	new = (ugnidev_msg_buf_t*)malloc(sizeof(ugnidev_msg_buf_t));

        if(new == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	new->buf_addr =  NULL;
	new->buf_len = 0;
	new->cached = false;
	new->registered = false;
	new->from_pool = false;
        new->next = NULL;

        if(empty_reg_cache_pool())
                free_reg_cache_pool.first = new;
        else
                free_reg_cache_pool.last->next = new;

        free_reg_cache_pool.last = new;
	free_reg_cache_pool.num_buf++;

        return UGNIDEV_OK;
}

static inline ugnidev_error_t create_reg_cache_pool()
{
	ugnidev_error_t rc;
	int i;

	free_reg_cache_pool.first = NULL;
	free_reg_cache_pool.last = NULL;
	free_reg_cache_pool.num_buf = 0;

	for (i=0;i<UGNIDEV_MSG_BUF_POOL_SIZE;i++)
	{
		rc = insert_new_buf();
		if(rc != UGNIDEV_OK)
			return rc;
	}

	LOG_INFO("Msg buffer pool has been created with %u entries (entry size is %u)", UGNIDEV_MSG_BUF_POOL_SIZE, sizeof(ugnidev_msg_buf_t));

	return UGNIDEV_OK;
}

static inline void destroy_reg_cache_pool()
{
	ugnidev_msg_buf_t *current;
	int count = 0;

        if(empty_reg_cache_pool())
                return;

        current = free_reg_cache_pool.first;

        while(current != NULL)
        {
                free_reg_cache_pool.first = current->next;
                free(current);
		free_reg_cache_pool.num_buf--;
		count++;
                current = free_reg_cache_pool.first;
        }

	LOG_INFO("Msg buffer pool has been destroyed (%u entries have been freed)", count);

	free_reg_cache_pool.first = NULL;
        free_reg_cache_pool.last  = NULL;
	free_reg_cache_pool.num_buf = 0;
}

static inline ugnidev_msg_buf_t* get_free_msg_buf()
{
	ugnidev_error_t rc;
	ugnidev_msg_buf_t *out = NULL;

	if(empty_reg_cache_pool())
        {
		rc = insert_new_buf();
		if(rc != UGNIDEV_OK)
			return NULL;

		LOG_WARN("Msg buffer pool was empty. New entry has been created");
	}

	out = free_reg_cache_pool.first;
	free_reg_cache_pool.first = free_reg_cache_pool.first->next;

	if (out->next == NULL)
		free_reg_cache_pool.last = NULL;

	free_reg_cache_pool.num_buf--;

	LOG_TRACE("Got msg buffer 0x%x",out);

	return out;
}

static inline void put_free_msg_buf(ugnidev_msg_buf_t *msg_buf)
{
	if(empty_reg_cache_pool())
		free_reg_cache_pool.first = msg_buf;
	else
		free_reg_cache_pool.last->next = msg_buf;

	free_reg_cache_pool.last = msg_buf;
	free_reg_cache_pool.num_buf++;

	LOG_TRACE("Put msg buffer 0x%x (buf_addr 0x%x)",msg_buf, msg_buf->buf_addr);

	msg_buf->buf_addr = NULL;
	msg_buf->cached = false;
	msg_buf->registered = false;
	msg_buf->next = NULL;
}

static inline void insert_buf(ugnidev_reg_cache_t *reg_cache, ugnidev_msg_buf_t *new, ugnidev_req_type_t type)
{
	new->cached = true;
	new->next = NULL;

	if(empty_reg_cache(reg_cache))
		reg_cache->first = new;
	else
		reg_cache->last->next = new;

	reg_cache->last = new;
	reg_cache->num_buf++;
	(type == UGNIDEV_REQ_SEND)? reg_cache->num_send_buf++ : reg_cache->num_recv_buf++;

	LOG_TRACE("Inserted msg buffer 0x%x (%s): buf_addr 0x%x, buf_len %u, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", new, get_req_type_str(type), new->buf_addr, new->buf_len, new->mem_handle.qword1, new->mem_handle.qword2);
}

static inline ugnidev_msg_buf_t* get_registered_msg_buf(ugnidev_reg_cache_t *reg_cache,  void *buf_addr, uint32_t buf_len)
{
	ugnidev_error_t rc;
	ugnidev_msg_buf_t *current = NULL;

	if(empty_reg_cache(reg_cache))
		return NULL;

	reg_cache->tries++;

	current = reg_cache->first;

	while(current != NULL)
	{
		if(current->buf_addr == buf_addr && current->buf_len >= buf_len)
		{
			reg_cache->hits++;
			LOG_TRACE("regcache hit! msg buffer 0x%x: buf_addr 0x%x, buf_len %u, mem_hndl.qword1 0x%x, mem_hndl.qword2 0x%x", current, current->buf_addr, current->buf_len, current->mem_handle.qword1, current->mem_handle.qword2);
			return current;
		}

		current = current->next;
	}

	return NULL;
}

ugnidev_error_t create_reg_cache(ugnidev_reg_cache_t *reg_cache, ugnidev_nic_t *nic, bool use_regcache, int32_t max_nbuf, int32_t mem_reg_max)
{
	ugnidev_error_t rc;

	mem_reg_send_max = mem_reg_max/2;
	mem_reg_recv_max = mem_reg_max - mem_reg_send_max;
	mem_reg_send_count = 0;
	mem_reg_recv_count = 0;

	if(max_nbuf == 0)
	{
		/* Autoselect */
		if(mem_reg_max < 0)
			/* This means no limit */
			reg_cache->max_nbuf = -1;
		else
			/* The 40% of the maximum number of memory registrations can be cached */
			reg_cache->max_nbuf = mem_reg_max*0.4;
	}
	else
		reg_cache->max_nbuf = max_nbuf;

	reg_cache->first = NULL;
	reg_cache->last = NULL;
	reg_cache->nic = nic;
	reg_cache->num_buf = 0;
	reg_cache->num_send_buf = 0;
	reg_cache->num_recv_buf = 0;
	reg_cache->tries = 0;
	reg_cache->hits = 0;
	reg_cache->use_regcache = use_regcache;

	if(empty_reg_cache_pool())
	{
		rc = create_reg_cache_pool();
		if(rc != UGNIDEV_OK)
			return rc;
	}

	LOG_INFO("regcache has been created: max_nbuf %d, mem_reg_send_max %d, mem_reg_recv_max %d", reg_cache->max_nbuf, mem_reg_send_max, mem_reg_recv_max);

	return UGNIDEV_OK;
}

bool empty_reg_cache(ugnidev_reg_cache_t *reg_cache)
{
	bool result = (reg_cache->first == NULL)? true : false;
	return result;
}

ugnidev_error_t destroy_reg_cache(ugnidev_reg_cache_t *reg_cache)
{
	ugnidev_error_t rc;
	ugnidev_msg_buf_t *current = NULL;
	int count = 0;

        if(empty_reg_cache(reg_cache))
	{
		destroy_reg_cache_pool();
		return UGNIDEV_OK;
	}

        current = reg_cache->first;

        while(current != NULL)
        {
                reg_cache->first = current->next;

		/* Deregister the memory associated for the message buffer with the NIC */
		rc = deregister_mem(reg_cache->nic->gni_nic_handle, &current->mem_handle);
		if (rc != UGNIDEV_OK)
			return rc;

		put_free_msg_buf(current);

		count++;
                current = reg_cache->first;
        }

	LOG_INFO("regcache has been destroyed (%u entries have been removed): %llu hits of %llu tries (%2.2f%%)", count, reg_cache->hits, reg_cache->tries, ((double)reg_cache->hits/reg_cache->tries)*100);

	reg_cache->first = NULL;
        reg_cache->last  = NULL;
	reg_cache->num_buf = 0;
	reg_cache->num_send_buf = 0;
	reg_cache->num_recv_buf = 0;
	reg_cache->max_nbuf = 0;
	reg_cache->tries = 0;
	reg_cache->hits = 0;

	mem_reg_send_max = 0;
	mem_reg_recv_max = 0;
	mem_reg_send_count = 0;
	mem_reg_recv_count = 0;

	destroy_reg_cache_pool();

	return UGNIDEV_OK;
}

ugnidev_error_t get_reg_cache_msg_buf(ugnidev_reg_cache_t *reg_cache, struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	int32_t *mem_reg_max_tmp;
	int32_t *mem_reg_count;
	uint32_t *num_buf;

	if(reg_cache->use_regcache == true)
	{
		/* Get the message buffer from the regcache */
		request->msg_buf = get_registered_msg_buf(reg_cache, request->buf_addr, request->buf_len);
		if(request->msg_buf != NULL)
			return UGNIDEV_OK;
	}

	/* This means that we are not using the regcache or the message buffer was not cached */

	if(request->type == UGNIDEV_REQ_SEND)
	{
		mem_reg_max_tmp = &mem_reg_send_max;
		mem_reg_count = &mem_reg_send_count;
		num_buf = &reg_cache->num_send_buf;
	}
	else
	{
		mem_reg_max_tmp = &mem_reg_recv_max;
		mem_reg_count = &mem_reg_recv_count;
		num_buf = &reg_cache->num_recv_buf;
	}

	/* Check if the maximum number of concurrent memory registrations has been reached */
	if(*mem_reg_max_tmp > 0 && *mem_reg_count >= *mem_reg_max_tmp)
	{
		if(reg_cache->use_regcache == false)
			return UGNIDEV_ERR_OUT_OF_RESOURCE;
		
		if(reg_cache->max_nbuf > 0 && *num_buf < *mem_reg_max_tmp)
			return UGNIDEV_ERR_OUT_OF_RESOURCE;

		ERROR(UGNIDEV_ERR_GNI, "The maximum number of concurrent memory registrations has been reached (error code GNI_RC_ERROR_RESOURCE)");
	}

	/* Get a free message buffer to use */
	request->msg_buf = get_free_msg_buf();
	if(request->msg_buf == NULL)
		return UGNIDEV_ERR_OUT_OF_MEMORY;

	request->msg_buf->buf_addr = request->buf_addr;
	request->msg_buf->buf_len = request->buf_len;

	/* Register the message buffer with the NIC */
	rc = register_mem(reg_cache->nic->gni_nic_handle, request->msg_buf->buf_addr, request->msg_buf->buf_len, NULL, GNI_MEM_READWRITE | GNI_MEM_RELAXED_PI_ORDERING, &request->msg_buf->mem_handle);
	if (rc != UGNIDEV_OK)
	{
		/* Put the message buffer back to the pool */
		put_free_msg_buf(request->msg_buf);
		request->msg_buf = NULL;

		if(rc == UGNIDEV_ERR_OUT_OF_RESOURCE)
		{
			if(*mem_reg_max_tmp > 0)
				/* Update the registration limit */
				*mem_reg_max_tmp = *mem_reg_count;

			if(reg_cache->use_regcache == false)
				return UGNIDEV_ERR_OUT_OF_RESOURCE;

			if(reg_cache->max_nbuf > 0 && *num_buf < *mem_reg_max_tmp)
				return UGNIDEV_ERR_OUT_OF_RESOURCE;
	
			ERROR(UGNIDEV_ERR_GNI, "The maximum number of concurrent memory registrations has been reached (error code GNI_RC_ERROR_RESOURCE)");
		}
		return rc;
	}

	request->msg_buf->registered = true;
	(*mem_reg_count)++;

	if(reg_cache->use_regcache == true)
	{
		if(reg_cache->max_nbuf <= 0 || reg_cache->num_buf < reg_cache->max_nbuf)
		{
			/* Insert the message buffer into the regcache */
			insert_buf(reg_cache, request->msg_buf, request->type);
			return UGNIDEV_OK;
		}
		LOG_DEBUG("regcache is full! (num_buf %u, max_nbuf %u)", reg_cache->num_buf, reg_cache->max_nbuf);
	}

	return UGNIDEV_OK;
}

ugnidev_error_t put_reg_cache_msg_buf(ugnidev_reg_cache_t *reg_cache, struct ugnidev_req *request)
{
	ugnidev_error_t rc;
	int32_t *mem_reg_count;

	if(reg_cache->use_regcache == false || request->msg_buf->cached == false)
	{
		/* Deregister the message buffer with the NIC */
		rc = deregister_mem(reg_cache->nic->gni_nic_handle, &request->msg_buf->mem_handle);
		if (rc != UGNIDEV_OK)
			return rc;

		if(request->type == UGNIDEV_REQ_SEND)
			mem_reg_count = &mem_reg_send_count;
		else
			mem_reg_count = &mem_reg_recv_count;

		(*mem_reg_count)--;

		/* Put the message buffer back to the pool */
		put_free_msg_buf(request->msg_buf);
	}

	return UGNIDEV_OK;
}

