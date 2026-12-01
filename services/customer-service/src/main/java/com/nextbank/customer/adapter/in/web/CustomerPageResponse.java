package com.nextbank.customer.adapter.in.web;

import java.util.List;
import java.util.UUID;

record CustomerPageResponse(List<CustomerResponse> items, UUID next) {}
