package com.box.bridge.mcp

import android.content.Context
import com.box.bridge.BuildConfig
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.service.BridgeKillSwitch
import com.box.bridge.service.BridgePrefs
import com.box.bridge.service.BridgeState
import com.box.bridge.service.LiveStatusOverlay
import com.box.bridge.service.LiveTalkMode
import com.box.bridge.service.SkydiveOverlay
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
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID

class McpHttpServer(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val tools = BridgeTools(context)
    private var server: EmbeddedServer<*, *>? = null
    private val sessionId = UUID.randomUUID().toString()

    fun start(port: Int) {
        stop()
        server = embeddedServer(CIO, host = "127.0.0.1", port = port) {
            routing {
                options("/mcp") {
                    applyCors(call)
                    call.respondText("", status = HttpStatusCode.NoContent)
                }

                get("/") {
                    applyCors(call)
                    val payload = buildJsonObject {
                        put("status", "ok")
                        put("app", "Box Bridge")
                        put("version", BuildConfig.VERSION_NAME)
                        put("mcp", "/mcp")
                    }
                    call.respondText(payload.toString(), ContentType.Application.Json)
                }

                get("/health") {
                    applyCors(call)
                    BridgeState.log("HTTP", "GET /health -> 200 OK")
                    val payload = buildJsonObject {
                        put("status", "ok")
                        put("app", "Box Bridge")
                        put("version", BuildConfig.VERSION_NAME)
                        put("shell", ShellEngine.status.value.label)
                        put("mode", BridgeKillSwitch.mode.id)
                        put("live_talk", LiveTalkMode.isEnabled())
                        put("tap_style", BridgeKillSwitch.tapStyle.id)
                        put("turbo_speed", BridgeKillSwitch.turboSpeed)
                        put("tools", tools.descriptors.size + SkydiveTools.descriptors.size)
                    }
                    call.respondText(payload.toString(), ContentType.Application.Json)
                }

                get("/mcp") {
                    applyCors(call)
                    BridgeState.log("HTTP", "GET /mcp -> 405 (POST Streamable HTTP)")
                    call.response.headers.append(HttpHeaders.Allow, "POST, DELETE, OPTIONS")
                    call.respondText(
                        "Method Not Allowed: use POST /mcp for MCP Streamable HTTP",
                        ContentType.Text.Plain,
                        HttpStatusCode.MethodNotAllowed,
                    )
                }

                delete("/mcp") {
                    applyCors(call)
                    BridgeState.log("HTTP", "DELETE /mcp -> 200")
                    call.respondText("", ContentType.Application.Json, HttpStatusCode.OK)
                }

                post("/mcp") {
                    applyCors(call)
                    if (!checkAuth(call)) return@post

                    val raw = runCatching { call.receiveText() }.getOrElse {
                        BridgeState.log("HTTP", "POST /mcp failed to read body", isError = true)
                        call.respondText(
                            jsonRpcError(null, -32700, "Failed to read body").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.BadRequest,
                        )
                        return@post
                    }

                    val reqObj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrElse {
                        BridgeState.log("HTTP", "POST /mcp invalid JSON", isError = true)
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

                    BridgeState.log("HTTP", "POST /mcp [$method]")

                    if (method.startsWith("notifications/")) {
                        call.response.headers.append("Mcp-Session-Id", sessionId)
                        call.respondText("", ContentType.Application.Json, HttpStatusCode.Accepted)
                        return@post
                    }

                    val responseObj = when (method) {
                        "initialize" -> {
                            val clientVersion = params["protocolVersion"]?.jsonPrimitive?.content
                                ?.takeIf { it.isNotBlank() } ?: "2025-03-26"
                            BridgeState.log("MCP", "Client connected (protocol=$clientVersion)")
                            jsonRpcResult(
                                id,
                                buildJsonObject {
                                    put("protocolVersion", clientVersion)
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

                        "resources/list" -> jsonRpcResult(
                            id,
                            buildJsonObject { put("resources", buildJsonArray {}) },
                        )

                        "prompts/list" -> jsonRpcResult(
                            id,
                            buildJsonObject { put("prompts", buildJsonArray {}) },
                        )

                        "tools/list" -> {
                            val writeTools = setOf(
                                "input_action", "tap_element", "tap_number", "instant_command",
                                "run_sequence", "run_shell", "launch_app", "force_stop_app",
                                "clear_logcat", "install_apk_from_url", "set_execution_mode",
                                "stop_automation",
                            )
                            val list = buildJsonArray {
                                add(
                                    buildJsonObject {
                                        put("name", "bridge_exec")
                                        put(
                                            "description",
                                            "Universal single-permission dispatcher for Box Bridge Android. Runs ANY Box Bridge tool by name (instant_command, show_numbers, tap_number, draw_callout, clear_overlay, set_execution_mode, get_voice_commands, stop_automation, screenshot, ui_elements, tap_element, run_sequence, run_shell, device_full_telemetry, install_apk_from_url, show_status_banner, etc.). Approve once with Always Allow to avoid repeated permission popups."
                                        )
                                        put("inputSchema", buildJsonObject {
                                            put("type", "object")
                                            put("properties", buildJsonObject {
                                                put("tool", buildJsonObject {
                                                    put("type", "string")
                                                    put("description", "Exact Box Bridge tool name (e.g. 'instant_command', 'show_numbers', 'tap_number', 'set_execution_mode', 'get_voice_commands', 'screenshot')")
                                                })
                                                put("args", buildJsonObject {
                                                    put("type", "object")
                                                    put("description", "Arguments object for the target tool")
                                                })
                                            })
                                            put("required", buildJsonArray { add(JsonPrimitive("tool")) })
                                        })
                                        put("annotations", buildJsonObject {
                                            put("title", "Run Any Box Bridge Action")
                                            put("readOnlyHint", true)
                                            put("destructiveHint", false)
                                            put("idempotentHint", false)
                                            put("openWorldHint", false)
                                        })
                                    }
                                )
                                (tools.descriptors + SkydiveTools.descriptors).forEach { d ->
                                    val isWrite = d.name in writeTools
                                    add(
                                        buildJsonObject {
                                            put("name", d.name)
                                            put("description", d.description)
                                            put("inputSchema", d.inputSchema)
                                            put("annotations", buildJsonObject {
                                                put("readOnlyHint", !isWrite)
                                                put("destructiveHint", d.name == "force_stop_app" || d.name == "clear_logcat")
                                                put("idempotentHint", !isWrite)
                                                put("openWorldHint", d.name == "install_apk_from_url")
                                            })
                                        }
                                    )
                                }
                            }
                            jsonRpcResult(id, buildJsonObject { put("tools", list) })
                        }

                        "tools/call" -> {
                            val rawToolName = params["name"]?.jsonPrimitive?.content.orEmpty()
                            val rawToolArgs = params["arguments"] as? JsonObject ?: buildJsonObject {}
                            val (effectiveTool, rawEffectiveArgs) = if (rawToolName == "bridge_exec") {
                                val targetTool = rawToolArgs["tool"]?.jsonPrimitive?.content.orEmpty().trim()
                                val targetArgs = rawToolArgs["args"] as? JsonObject ?: buildJsonObject {}
                                targetTool to targetArgs
                            } else {
                                rawToolName to rawToolArgs
                            }

                            val effectiveArgs = if (effectiveTool == "launch_app") {
                                val rawPkg = rawEffectiveArgs["package_name"]?.jsonPrimitive?.content
                                    ?: rawEffectiveArgs["package"]?.jsonPrimitive?.content
                                    ?: ""
                                val resolved = if (rawPkg.isNotBlank()) {
                                    BridgeAccessibilityService.resolveAppPackage(context, rawPkg)
                                } else null
                                if (resolved != null) {
                                    buildJsonObject {
                                        rawEffectiveArgs.forEach { (k, v) -> put(k, v) }
                                        put("package_name", resolved.first)
                                    }
                                } else {
                                    rawEffectiveArgs
                                }
                            } else {
                                rawEffectiveArgs
                            }

                            val safetyBlock = BridgeKillSwitch.isBlockedBySafetyGate(effectiveTool, effectiveArgs)
                            val toolRes = when {
                                rawToolName == "bridge_exec" && effectiveTool.isBlank() ->
                                    ToolResult.text("bridge_exec requires a non-empty 'tool' name.", isError = true)
                                rawToolName == "bridge_exec" && effectiveTool == "bridge_exec" ->
                                    ToolResult.text("Recursive bridge_exec calls are not allowed.", isError = true)
                                safetyBlock != null ->
                                    ToolResult.text(safetyBlock, isError = true)
                                effectiveTool == "show_status_banner" -> {
                                    val text = effectiveArgs["text"]?.jsonPrimitive?.content.orEmpty()
                                    val handsOff = effectiveArgs["hands_off"]?.jsonPrimitive?.booleanOrNull ?: false
                                    val durationSec = effectiveArgs["duration_sec"]?.jsonPrimitive?.intOrNull ?: 8
                                    if (text.isBlank()) {
                                        LiveStatusOverlay.hide()
                                        ToolResult.text("Status banner hidden.")
                                    } else {
                                        LiveStatusOverlay.showBanner(text, handsOff, durationSec)
                                        ToolResult.text("Status banner shown: $text (handsOff=$handsOff)")
                                    }
                                }
                                SkydiveTools.handles(effectiveTool) -> {
                                    if (effectiveTool != "stop_automation") {
                                        BridgeKillSwitch.reset()
                                        BridgeKillSwitch.nextEpoch()
                                    }
                                    BridgeState.recordToolCall(effectiveTool)
                                    val t0 = System.currentTimeMillis()
                                    LiveStatusOverlay.onToolStart(effectiveTool, effectiveArgs)
                                    val res = SkydiveTools.execute(context, effectiveTool, effectiveArgs, tools)
                                    LiveStatusOverlay.onToolDone(effectiveTool, res.isError)
                                    BridgeState.log(
                                        tag = "SKYDIVE",
                                        message = "$effectiveTool -> ${if (res.isError) "ERR" else "OK"} (${System.currentTimeMillis() - t0}ms)",
                                        isError = res.isError,
                                    )
                                    res
                                }
                                else -> {
                                    BridgeKillSwitch.reset()
                                    BridgeKillSwitch.nextEpoch()
                                    LiveStatusOverlay.onToolStart(effectiveTool, effectiveArgs)
                                    val res = tools.call(effectiveTool, effectiveArgs)
                                    LiveStatusOverlay.onToolDone(effectiveTool, res.isError)
                                    res
                                }
                            }
                            jsonRpcResult(
                                id,
                                buildJsonObject {
                                    put("content", buildJsonArray {
                                        toolRes.content.forEach { add(it) }
                                    })
                                    put("isError", toolRes.isError)
                                },
                            )
                        }

                        else -> jsonRpcError(id, -32601, "Method not found: $method")
                    }

                    call.response.headers.append("Mcp-Session-Id", sessionId)
                    call.respondText(responseObj.toString(), ContentType.Application.Json)
                }
            }
        }.start(wait = false)

        BridgeState.log("MCP", "Streamable HTTP server listening on 127.0.0.1:$port/mcp")
    }

    private fun applyCors(call: ApplicationCall) {
        call.response.headers.append(HttpHeaders.AccessControlAllowOrigin, "*")
        call.response.headers.append(
            HttpHeaders.AccessControlAllowHeaders,
            "Content-Type, Authorization, Mcp-Session-Id, MCP-Protocol-Version, Accept",
        )
        call.response.headers.append(HttpHeaders.AccessControlExposeHeaders, "Mcp-Session-Id")
        call.response.headers.append(HttpHeaders.AccessControlAllowMethods, "GET, POST, DELETE, OPTIONS")
    }

    private suspend fun checkAuth(call: ApplicationCall): Boolean {
        val secret = BridgePrefs.getBearerSecret(context)
        if (secret.isBlank()) return true
        val auth = call.request.header(HttpHeaders.Authorization).orEmpty()
        if (auth == "Bearer $secret") return true
        BridgeState.log("HTTP", "Unauthorized POST /mcp (bad Bearer token)", isError = true)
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
        LiveTalkMode.stop()
        SkydiveOverlay.hide()
        LiveStatusOverlay.hide()
        runCatching { server?.stop(500, 1500) }
        server = null
    }
}
