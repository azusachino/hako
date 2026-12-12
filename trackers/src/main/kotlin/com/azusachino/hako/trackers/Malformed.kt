package com.azusachino.hako.trackers

/**
 * A 200 whose body a client cannot make sense of. It is never a reason to crash: `docs/spec.md`
 * rule 10 treats it like any other failure it may retry.
 */
internal class MalformedBody(message: String) : RuntimeException(message)

internal fun malformed(message: String): Nothing = throw MalformedBody(message)

/**
 * A 200 that answers *no*: a field the operation itself reports as an error, such as a mutation's
 * own `error`. It is never an exception out of a client — rule 10's rejected case.
 */
internal class RejectedBody(val reason: String) : RuntimeException(reason)

internal fun rejected(reason: String): Nothing = throw RejectedBody(reason)
