package com.nextbank.customer.adapter.in.web;

import com.nextbank.customer.application.CustomerPage;
import com.nextbank.customer.application.CustomerView;
import org.mapstruct.Mapper;

@Mapper(componentModel = "spring")
interface ApiMapper {

    CustomerResponse toResponse(CustomerView view);

    CustomerPageResponse toResponse(CustomerPage page);
}
