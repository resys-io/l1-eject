package io.resys.l1eject.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marker kept on copied flow-task Input / Output classes so their source compiles unchanged; carries no behaviour. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ServiceData {
  String value() default "";
}
