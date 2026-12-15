package io.resys.l1eject.support;

/**
 * Stand-in for the engine runtime a flow task may take as its second parameter; it has no methods.
 * WARNING: a copied flow task that calls the runtime doesn't compile against this and has to be ported by hand.
 */
public interface Runtime {
  /** The one instance generated flows pass to flow tasks. */
  Runtime INSTANCE = new Runtime() {};
}
