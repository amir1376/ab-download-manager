// Compatibility helper for the older coroutines jar bundled with local Kotlin 1.9.
// Gradle uses its real MutableStateFlow.update extension; never add this to app sources.
package kotlinx.coroutines.flow
inline fun <T> MutableStateFlow<T>.update(transform: (T) -> T) {
    while(true) { val old = value; if(compareAndSet(old,transform(old))) return }
}
