package com.opay;

import java.lang.annotation.*;
import org.springframework.context.annotation.Import;


@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(OutboxConfiguration.class)
public @interface EnableOutbox {
}
