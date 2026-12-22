
#include "ugnidev_req_list.h"
#include "ugnidev_req.h"


ugnidev_req_list_t free_req_pool;


static inline bool empty_req_pool()
{
	bool result = (free_req_pool.first == NULL)? true : false;
	return result;
}

static inline ugnidev_error_t insert_new_req()
{
        struct ugnidev_req *new = NULL;

	new = (struct ugnidev_req *)malloc(sizeof(struct ugnidev_req));

        if(new == NULL)
		ERROR(UGNIDEV_ERR_OUT_OF_MEMORY, "malloc returned error %d: %s", errno, strerror(errno));

	new->buf_addr =  NULL;
	new->buf_len = 0;
	new->msg_buf = NULL;
	new->list = NULL;
        new->next = NULL;

        if(empty_req_pool())
                free_req_pool.first = new;
        else
                free_req_pool.last->next = new;

        free_req_pool.last = new;
	free_req_pool.size++;

        return UGNIDEV_OK;
}

static inline ugnidev_error_t create_req_pool()
{
	ugnidev_error_t rc;
	int i, num;

	free_req_pool.first = NULL;
	free_req_pool.last = NULL;
	free_req_pool.size = 0;
	num = UGNIDEV_REQ_POOL_SIZE / sizeof(struct ugnidev_req);

	for (i=0;i<num;i++)
	{
		rc = insert_new_req();
		if(rc != UGNIDEV_OK)
			return rc;
	}

	if(free_req_pool.size != num)
		ERROR(UGNIDEV_ERR_INTERNAL, "Incorrect list size (list->size %u, size %u)", free_req_pool.size, num);

	LOG_INFO("Request pool has been created with %u entries (entry size is %u)", num, sizeof(struct ugnidev_req));

	return UGNIDEV_OK;
}

static inline void destroy_req_pool()
{
	struct ugnidev_req *current;
	int count = 0;

        if(empty_req_pool())
                return;

        current = free_req_pool.first;

        while(current != NULL)
        {
                free_req_pool.first = current->next;
                free(current);
		free_req_pool.size--;
		count++;
                current = free_req_pool.first;
        }

	LOG_INFO("Request pool has been destroyed (%u entries have been freed)", count);

	free_req_pool.first = NULL;
        free_req_pool.last  = NULL;
	free_req_pool.size  = 0;
}

static inline struct ugnidev_req* get_req()
{
	ugnidev_error_t rc;
	struct ugnidev_req *out = NULL;

	if(empty_req_pool())
        {
		rc = insert_new_req();
		if(rc != UGNIDEV_OK)
			return NULL;

		LOG_WARN("Request pool was empty. New entry has been created");
	}

	out = free_req_pool.first;
	free_req_pool.first = free_req_pool.first->next;

	if (out->next == NULL)
		free_req_pool.last = NULL;

	free_req_pool.size--;

	LOG_TRACE("Got entry 0x%x",out);

	return out;
}

static inline void put_req(struct ugnidev_req *entry)
{
	entry->ep = NULL;
	entry->buf_addr =  NULL;
	entry->msg_buf = NULL;
	entry->list = NULL;
	entry->next = NULL;

	if(empty_req_pool())
		free_req_pool.first = entry;
	else
		free_req_pool.last->next = entry;

	free_req_pool.last = entry;
	free_req_pool.size++;

	LOG_TRACE("Put entry 0x%x",entry);
}

ugnidev_error_t create_req_list(ugnidev_req_list_t *list)
{
	ugnidev_error_t rc;

	list->first = NULL;
	list->last = NULL;
	list->size = 0;

	if(empty_req_pool())
	{
		rc = create_req_pool();
		if(rc != UGNIDEV_OK)
			return rc;
	}

	return UGNIDEV_OK;
}

uint32_t get_req_list_size(ugnidev_req_list_t *list)
{
	return list->size;
}

bool empty_req_list(ugnidev_req_list_t *list)
{
	bool result = (list->first == NULL)? true : false;
	return result;
}

struct ugnidev_req* insert_req(ugnidev_req_list_t *list)
{
	struct ugnidev_req *new = NULL;

	if((new = get_req()) == NULL)
		return NULL;

	new->list = (void*)list;
	new->next = NULL;

	if(empty_req_list(list))
		list->first = new;
	else
		list->last->next = new;

	list->last = new;
	list->size++;

	LOG_TRACE("Inserted request 0x%x",new);

	return new;
}

void prepend_req(ugnidev_req_list_t *list, struct ugnidev_req* request)
{
	request->list = (void*)list;
	request->next = list->first;

	if(empty_req_list(list))
		list->last = request;

	list->first = request;
	list->size++;

	LOG_TRACE("Prepend request 0x%x",request);
}

void append_req(ugnidev_req_list_t *list, struct ugnidev_req* request)
{
	request->list = (void*)list;
	request->next = NULL;

	if(empty_req_list(list))
		list->first = request;
	else
		list->last->next = request;

	list->last = request;
	list->size++;

	LOG_TRACE("Append request 0x%x",request);
}

ugnidev_error_t remove_req(ugnidev_req_list_t *list, struct ugnidev_req* request, bool free_request)
{
	struct ugnidev_req *current, *previous;

	if(empty_req_list(list))
		ERROR(UGNIDEV_ERR_INVALID_PARAM, "List is empty");

	current = list->first;
	previous = NULL;

	while(current != NULL)
	{
		if(current == request)
		{
			if(current == list->first)
				list->first = current->next;
			if(current == list->last)
				list->last = previous;
			if(previous != NULL)
				previous->next = current->next;

			current->list = NULL;
			list->size--;

			if(free_request == true)
				put_req(current);

			LOG_TRACE("Removed request 0x%x",request);

			return UGNIDEV_OK;
		}
		previous = current;
		current = current->next;
	}

	ERROR(UGNIDEV_ERR_NOT_FOUND, "Request 0x%x not found",request);
}

void destroy_req_list(ugnidev_req_list_t *list)
{
	struct ugnidev_req *current;
	int count = 0;

	destroy_req_pool();

        if(empty_req_list(list))
                return;

        current = list->first;

        while(current != NULL)
        {
                list->first = current->next;
                free(current);
		list->size--;
		count++;
                current = list->first;
        }

	LOG_INFO("Request list has been destroyed (%u entries have been freed)", count);

	list->first = NULL;
        list->last  = NULL;
	list->size  = 0;
}

struct ugnidev_req* match_unexp_req(ugnidev_req_list_t *list, uint32_t rank, uint32_t tag, uint32_t tag_mask, bool remove)
{
	struct ugnidev_req *current, *previous;

	if(empty_req_list(list))
		return NULL;

	current = list->first;
	previous = NULL;

	while(current!=NULL)
	{
		if(current->state != UGNIDEV_REQ_STATE_MATCHED)
		{
			if (rank == current->msg_header.peer_rank || rank == UGNIDEV_ANY_RANK)
			{
				if(!((tag ^ current->msg_header.tag) & tag_mask))
				{
					/* match! */
					LOG_TRACE("Unexpected request 0x%x match!: rank %u (req peer_rank %u), tag 0x%x (req tag 0x%x), tag_mask 0x%x", current, rank, current->msg_header.peer_rank, tag, current->msg_header.tag, tag_mask);

					if(remove == true)
					{
						if(current == list->first)
							list->first = current->next;
						if(current == list->last)
							list->last = previous;
						if(previous != NULL)
							previous->next = current->next;

						current->list = NULL;
						list->size--;

						LOG_TRACE("Removed request 0x%x",current);
					}
					return current;
				}
			}
		}
		previous = current;
		current = current->next;
	}
	return NULL;
}

struct ugnidev_req* match_posted_req(ugnidev_req_list_t *list, ugnidev_msg_header_t *msg_header, bool remove)
{
	struct ugnidev_req *current, *previous;

	if(empty_req_list(list))
		return NULL;

	current = list->first;
	previous = NULL;

	while(current!=NULL)
	{
		if(current->state == UGNIDEV_REQ_STATE_POSTED)
		{
			if (msg_header->peer_rank == current->msg_header.peer_rank || current->msg_header.peer_rank == UGNIDEV_ANY_RANK)
			{
				if(!((msg_header->tag ^ current->msg_header.tag) & current->tag_mask))
				{
					/* match! */
					LOG_TRACE("Posted request 0x%x match!: msg_header->peer_rank %u (req peer_rank %u), msg_header->tag 0x%x (req tag 0x%x), tag_mask 0x%x, msg_header->len %u (req len %u)", current, msg_header->peer_rank, current->msg_header.peer_rank, msg_header->tag, current->msg_header.tag, current->tag_mask, msg_header->len, current->msg_header.len);

					if(remove == true)
					{
						if(current == list->first)
							list->first = current->next;
						if(current == list->last)
							list->last = previous;
						if(previous != NULL)
							previous->next = current->next;

						current->list = NULL;
						list->size--;

						LOG_TRACE("Removed request 0x%x",current);
					}
					current->msg_header.type = msg_header->type;
					current->msg_header.peer_rank = msg_header->peer_rank;
					current->msg_header.tag = msg_header->tag;
					current->msg_header.len = msg_header->len;
					return current;
				}
			}
		}
		previous = current;
		current = current->next;
	}
	return NULL;
}

struct ugnidev_req* search_matched_req(ugnidev_req_list_t *list, ugnidev_msg_header_t *msg_header, bool remove)
{
	struct ugnidev_req *current, *previous;

	if(empty_req_list(list))
		return NULL;

	current = list->first;
	previous = NULL;

	while(current!=NULL)
	{
		if(current->state == UGNIDEV_REQ_STATE_MATCHED)
		{
			if (msg_header->peer_rank == current->msg_header.peer_rank || current->msg_header.peer_rank == UGNIDEV_ANY_RANK)
			{
				if(!((msg_header->tag ^ current->msg_header.tag) & current->tag_mask))
				{
					/* match! */
					LOG_TRACE("Request 0x%x match!: msg_header->peer_rank %u (req peer_rank %u), msg_header->tag 0x%x (req tag 0x%x), tag_mask 0x%x", current, msg_header->peer_rank, current->msg_header.peer_rank, msg_header->tag, current->msg_header.tag, current->tag_mask);
					if(remove == true)
					{
						if(current == list->first)
							list->first = current->next;
						if(current == list->last)
							list->last = previous;
						if(previous != NULL)
							previous->next = current->next;

						current->list = NULL;
						list->size--;

						LOG_TRACE("Removed request 0x%x",current);
					}
					return current;
				}
			}
		}
		previous = current;
		current = current->next;
	}
	return NULL;
}

