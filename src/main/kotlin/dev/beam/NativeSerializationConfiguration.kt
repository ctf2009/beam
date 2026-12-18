package dev.beam

import org.springframework.aot.hint.annotation.RegisterReflectionForBinding
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.ImportRuntimeHints
import org.springframework.aot.hint.RuntimeHints
import org.springframework.aot.hint.RuntimeHintsRegistrar
import org.springframework.aot.hint.MemberCategory

/** These persisted JSON roots are not visible in HTTP controller method signatures.
 * Register their nested property types too, so native cache reads behave like JVM reads.
 */
@Configuration(proxyBeanMethods = false)
@ImportRuntimeHints(KotlinCollectionHints::class)
@RegisterReflectionForBinding(
    StreamEntry::class, TorrentEntry::class, DiscoveryResult::class,
    TorBoxAccountTorrent::class, TorBoxSavedResult::class, SearchHistoryEntry::class,
    AnimeMappingSnapshot::class, VerifiedAnimeEpisode::class,
    TitleMetadata::class, EpisodeMetadata::class
)
class NativeSerializationConfiguration

/** Jackson's Kotlin introspector also inspects the runtime types of empty collections
 * held inside Map<String, Any> responses (for example the manifest's empty catalogs).
 */
class KotlinCollectionHints : RuntimeHintsRegistrar {
    override fun registerHints(hints: RuntimeHints, classLoader: ClassLoader?) {
        listOf(emptyList<Any>().javaClass, emptySet<Any>().javaClass, emptyMap<String, Any>().javaClass)
            .forEach { type ->
                hints.reflection().registerType(type, MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.INVOKE_PUBLIC_METHODS, MemberCategory.ACCESS_DECLARED_FIELDS)
            }
        hints.resources().registerPattern("kotlin/**/*.kotlin_builtins")
    }
}
