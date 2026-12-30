package com.box.bridge.mcp

import android.content.Context
import com.box.bridge.BuildConfig
import com.box.bridge.service.BridgePrefs
import com.box.bridge.service.BridgeState
import com.box.bridge.shell.ShellEngine
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class McpHttpServer(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val tools = BridgeTools(context)
    private var server: EmbeddedServer<*, *>? = null

    fun start(port: Int) {
        stop()
        server = embeddedServer(CIO, host = "127.0.0.1", port = port) {
            routing {
                options("/mcp") {
                    call.response.headers.append(HttpHeaders.AccessControlAllowOrigin, "*")
                    call.response.headers.append(HttpHeaders.AccessControlAllowHeaders, "Content-Type, Authorization, Mcp-Session-Id")
                    call.response.headers.append(HttpHeaders.AccessControlAllowMethods, "GET, POST, OPTIONS")
                    call.respondText("", status = HttpStatusCode.NoContent)
                }

                get("/health") {
                    val payload = buildJsonObject {
                        put("status", "ok")
                        put("app", "Box Bridge")
                        put("version", BuildConfig.VERSION_NAME)
                        put("shell", ShellEngine.status.value.label)
                        put("tools", tools.descriptors.size)
                    }
                    call.respondText(payload.toString(), ContentType.Application.Json)
                }

                get("/mcp") {
                    if (!checkAuth(call)) return@get
                    val payload = buildJsonObject {
                        put("status", "ready")
                        put("transport", "streamable-http")
                        put("endpoint", "/mcp")
                    }
                    call.respondText(payload.toString(), ContentType.Application.Json)
                }

                post("/mcp") {
                    call.response.headers.append(HttpHeaders.AccessControlAllowOrigin, "*")
                    if (!checkAuth(call)) return@post

                    val raw = runCatching { call.receiveText() }.getOrElse {
                        call.respondText(
                            jsonRpcError(null, -32700, "Failed to read body").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.BadRequest,
                        )
                        return@post
                    }

                    val reqObj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse {
                        call.respondText(
                            jsonRpcError(null, -32700, "Invalid JSON").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.BadRequest,
                        )
                        return@post
                    }

                    val id: JsonElement? = reqObj["id"]
                    val method = reqObj["method"]?.jsonPrimitive?.content.orEmpty()
                    val params = reqObj["params"] as? JsonObject ?: buildJsonObject {}

                    if (method.startsWith("notifications/")) {
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
                        return@post
                    }

                    val responseObj = when (method) {
                        "initialize" -> {
                            BridgeState.log("MCP", "Client connected (initialize)")
                            jsonRpcResult(
                                id,
                                buildJsonObject {
                                    put("protocolVersion", "2025-03-26")
                                    put("capabilities", buildJsonObject {
                                        put("tools", buildJsonObject { put("listChanged", false) })
                                    })
                                    put("serverInfo", buildJsonObject {
                                        put("name", "box-bridge-android")
                                        put("version", BuildConfig.VERSION_NAME)
                                    })
                                },
                            )
                        }

                        "ping" -> jsonRpcResult(id, buildJsonObject {})

                        "tools/list" -> {
                            val list = buildJsonArray {
                                tools.descriptors.forEach { d ->
                                    add(
                                        buildJsonObject {
                                            put("name", d.name)
                                            put("description", d.description)
                                            put("inputSchema", d.inputSchema)
                                        }
                                    )
                                }
                            }
                            jsonRpcResult(id, buildJsonObject { put("tools", list) })
                        }

                        "tools/call" -> {
                            val toolName = params["name"]?.jsonPrimitive?.content.orEmpty()
                            val toolArgs = params["arguments"] as? JsonObject ?: buildJsonObject {}
                            val (outputText, isError) = tools.call(toolName, toolArgs)
                            jsonRpcResult(
                                id,
                                buildJsonObject {
                                    put("content", buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "text")
                                                put("text", outputText)
                                            }
                                        )
                                    })
                                    put("isError", isError)
                                },
                            )
                        }

                        else -> jsonRpcError(id, -32601, "Method not found: $method")
                    }

                    call.respondText(responseObj.toString(), ContentType.Application.Json)
                }
            }
        }.start(wait = false)

        BridgeState.log("MCP", "Streamable HTTP server listening on 127.0.0.1:$port/mcp")
    }

    private suspend fun checkAuth(call: ApplicationCall): Boolean {
        val secret = BridgePrefs.getBearerSecret(context)
        if (secret.isBlank()) return true
        val auth = call.request.header(HttpHeaders.Authorization).orEmpty()
        if (auth == "Bearer $secret") return true
        call.respondText(
            jsonRpcError(null, -32001, "Unauthorized: invalid Bearer token").toString(),
            ContentType.Application.Json,
            HttpStatusCode.Unauthorized,
        )
        return false
    }

    private fun jsonRpcResult(id: JsonElement?, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        if (id != null) put("id", id)
        put("result", result)
    }

    private fun jsonRpcError(id: JsonElement?, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        if (id != null) put("id", id) else put("id", JsonPrimitive(""))
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    fun stop() {
        runCatching { server?.stop(500, 1500) }
        server = null
    }
}
