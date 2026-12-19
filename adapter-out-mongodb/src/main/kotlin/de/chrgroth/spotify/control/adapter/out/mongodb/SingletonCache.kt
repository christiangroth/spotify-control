package de.chrgroth.spotify.control.adapter.out.mongodb

/**
 * In-memory copy of a singleton read-model document. The app runs as a single instance and every write goes
 * through the owning repository adapter, so after the first load reads are served from memory and saves update
 * the cached value (write-through). Only tests that bypass the adapter need to call [invalidate].
 */
class SingletonCache<T : Any> {

  @Volatile
  private var loaded = false

  @Volatile
  private var value: T? = null

  fun get(load: () -> T?): T? {
    if (!loaded) {
      synchronized(this) {
        if (!loaded) {
          value = load()
          loaded = true
        }
      }
    }
    return value
  }

  fun put(newValue: T) {
    synchronized(this) {
      value = newValue
      loaded = true
    }
  }

  fun invalidate() {
    synchronized(this) {
      value = null
      loaded = false
    }
  }
}
