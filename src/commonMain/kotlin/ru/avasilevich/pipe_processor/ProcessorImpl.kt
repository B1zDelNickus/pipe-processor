/**
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to You under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ru.avasilevich.pipe_processor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

class Processor<T : Any>(
    private val matcher: ProcessorMatcherType<T> = { true },
    private val handlers: List<IProcessorHandler<T>> = listOf(),
    private val timeout: Long = 0L,
    private val parallelExecution: Boolean = false
) : IProcessorHandler<T> {

    override fun match(context: T, env: IProcessorEnvironment): Boolean = context.matcher(env)

    override suspend fun exec(context: T, env: IProcessorEnvironment) {
        val block: suspend () -> Unit = {
            if (parallelExecution) {
                execParallel(context, env)
            } else {
                execSequential(context, env)
            }
        }
        if (timeout > 0L) {
            withTimeout(timeout) { block() }
        } else {
            block()
        }
    }

    private suspend fun execSequential(context: T, env: IProcessorEnvironment) {
        for (handler in handlers) {
            if (handler.match(context, env)) {
                try {
                    handler.exec(context, env)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw HandlerExecutionException(
                        "Handler ${handler::class.simpleName} failed",
                        e
                    )
                }
            }
        }
    }

    private suspend fun execParallel(context: T, env: IProcessorEnvironment) {
        coroutineScope {
            handlers
                .filter { it.match(context, env) }
                .map { handler ->
                    async {
                        try {
                            handler.exec(context, env)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            throw HandlerExecutionException(
                                "Handler ${handler::class.simpleName} failed",
                                e
                            )
                        }
                    }
                }
                .awaitAll()
        }
    }

    suspend fun exec(context: T) {
        exec(context, DefaultProcessorEnvironment)
    }
}

class HandlerExecutionException(message: String, cause: Throwable) : RuntimeException(message, cause)
