package com.opay;

import java.lang.annotation.*;
import org.springframework.context.annotation.Import;


@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(OutboxConfugration.class)
public @interface EnableOutbox {
}
