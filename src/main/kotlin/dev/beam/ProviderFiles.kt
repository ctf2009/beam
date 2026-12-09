package dev.beam

/** Matching uses only metadata; links are attached after selection when the provider requires it. */
open class FileDescriptor(val path:String,val size:Long)

/** No generated toString: playback URLs are private bearer-like values. */
class ProviderFile(path:String,size:Long,val link:String):FileDescriptor(path,size)
