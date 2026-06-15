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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class SubProcessorWrapper<T : Any, S : Any>(
    private val matcher: ProcessorMatcherType<T> = { true },
    private val handlers: List<IProcessorHandler<S>> = listOf(),
    private val splitter: SubProcessorSplitterType<T, S> = { sequence { } },
    private val joiner: SubProcessorJoinerType<T, S> = { _: S, _: IProcessorEnvironment -> },
    private val bufferSizer: SubProcessorCoroutineBufferSize<T> = { 0 },
    private val contexter: SubProcessorCoroutineContextType<T> = { kotlin.coroutines.EmptyCoroutineContext },
    private val consumer: SubProcessorCoroutineConsumer<T> = { 1 },
    private val concurrencyLimiter: SubProcessorConcurrencyLimit<T> = { 0 }
) : IProcessorHandler<T> {

    override fun match(context: T, env: IProcessorEnvironment): Boolean = context.matcher(env)

    override suspend fun exec(context: T, env: IProcessorEnvironment) {
        val crContext = context.contexter(env)
        val consumers = context.consumer(env)
        val bSize = context.bufferSizer(env)
        val concLimit = context.concurrencyLimiter(env)

        withContext(crContext) {
            if (bSize < 0) {
                execSequential(context, env, concLimit)
            } else {
                execParallel(context, env, bSize, consumers, concLimit)
            }
        }
    }

    private suspend fun execSequential(
        context: T,
        env: IProcessorEnvironment,
        concLimit: Int
    ) {
        if (concLimit > 0) {
            val semaphore = Semaphore(concLimit)
            context.splitter(env).forEach { s ->
                semaphore.withPermit {
                    execHandlersAndJoin(context, s, env)
                }
            }
        } else {
            context.splitter(env).forEach { s ->
                execHandlersAndJoin(context, s, env)
            }
        }
    }

    private suspend fun execParallel(
        context: T,
        env: IProcessorEnvironment,
        bSize: Int,
        consumers: Int,
        concLimit: Int
    ) {
        val channel = Channel<S>(capacity = bSize)
        val semaphore = if (concLimit > 0) Semaphore(concLimit) else null

        coroutineScope {
            launch {
                try {
                    context.splitter(env).forEach { channel.send(it) }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    channel.close()
                }
            }

            if (consumers > 1) {
                repeat(consumers) {
                    launch {
                        for (item in channel) {
                            if (semaphore != null) {
                                semaphore.withPermit {
                                    execHandlersAndJoin(context, item, env)
                                }
                            } else {
                                execHandlersAndJoin(context, item, env)
                            }
                        }
                    }
                }
            } else {
                for (item in channel) {
                    if (semaphore != null) {
                        semaphore.withPermit {
                            execHandlersAndJoin(context, item, env)
                        }
                    } else {
                        execHandlersAndJoin(context, item, env)
                    }
                }
            }
        }
    }

    private suspend fun execHandlersAndJoin(context: T, item: S, env: IProcessorEnvironment) {
        for (handler in handlers) {
            if (handler.match(item, env)) {
                try {
                    handler.exec(item, env)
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
        context.joiner(item, env)
    }
}
