package io.skrastrek.aws.lambda.kotlin.coroutines

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/** Where blocking IO runs. */
internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
