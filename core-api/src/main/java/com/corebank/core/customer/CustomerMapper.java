package com.corebank.core.customer;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface CustomerMapper {

    /** INSERT 후 customer.id 가 채워진다(useGeneratedKeys). 반환값은 영향받은 행 수. */
    int insert(Customer customer);

    boolean existsById(long id);
}
