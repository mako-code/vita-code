package dev.mako.vita.code.thread

import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.clampMcpAppHeight
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** The object through which the relay talks to the app. Only the relay's own origin gets it. */
internal const val RelayBridge = "VitaRelay"

internal const val McpAppInlineMaxHeight = 420
private const val DocumentMessage = "t3-mcp-app-document"
private const val DocumentTimeoutMs = 5_000

/** Beyond this a message is not even read. The host refuses far smaller ones with an answer. */
private const val MaxEnvelope = 2_000_000

private fun scriptText(value: String): String = JsonPrimitive(value).toString()
    .replace("<", "\\u003c").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

private fun attribute(value: String): String = value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;")

/**
 * The page around an MCP app. The app is in a frame without an origin and can reach nothing here
 * but `postMessage`. The relay speaks only with the one document that hands it a port together with
 * [proof], checks before each message that this document still lives, and stops for good once the
 * frame shows anything else.
 *
 * [secret] marks what the relay itself says. [source] is the only address the frame may show.
 */
internal fun mcpRelayDocument(source: String, allow: String, secret: String, proof: String): String = """
<!doctype html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-src ${attribute(source.substringBefore('#').substringBefore('?'))}">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>html,body{margin:0;height:100%;background:transparent}iframe{border:0;display:block;width:100%;height:100%}</style></head>
<body><script>(function(){
"use strict";
var app=window.$RelayBridge,secret=${scriptText(secret)},proof=${scriptText(proof)};
var frame=document.createElement("iframe"),port=null,live=true,loaded=false,timer,unconfirmed=new Map(),probe=0;
function send(message){
  var use=navigator.userActivation;
  app.postMessage(JSON.stringify({secret:secret,active:!!(use&&use.isActive)&&document.activeElement===frame,message:message}));
}
function stop(reason){
  live=false;
  clearTimeout(timer);
  if(port){port.onmessage=null;port.close();port=null;}
  unconfirmed.clear();
  app.postMessage(JSON.stringify({secret:secret,stopped:reason}));
}
function lost(){stop(port?"navigated":"unlinked");}
window.addEventListener("pagehide",function(event){if(event.isTrusted&&live)lost();});
frame.addEventListener("load",function(){
  if(!live)return;
  if(loaded)lost();
  else if(!port)timer=setTimeout(function(){stop("unlinked");},$DocumentTimeoutMs);
  loaded=true;
});
function fromPort(event){
  var data=event.data;
  if(!live||!data)return;
  if(data.closed===true){stop("navigated");return;}
  if(!unconfirmed.has(data.alive))return;
  var message=unconfirmed.get(data.alive);
  unconfirmed.delete(data.alive);
  send(message);
}
window.addEventListener("message",function(event){
  if(!live||event.source!==frame.contentWindow)return;
  if(!port){
    var hello=event.data;
    if(!hello||hello.t3!=="$DocumentMessage"||hello.proof!==proof||event.ports.length!==1){
      event.ports.forEach(function(other){other.close();});
      stop("unlinked");
      return;
    }
    clearTimeout(timer);
    port=event.ports[0];
    port.onmessage=fromPort;
    return;
  }
  if(unconfirmed.size>=256)return;
  unconfirmed.set(probe,event.data);
  port.postMessage({alive:probe++});
});
app.onmessage=function(event){if(live&&port)port.postMessage({message:JSON.parse(event.data),origin:location.origin});};
frame.setAttribute("sandbox","allow-scripts allow-forms");
frame.setAttribute("allow",${scriptText(allow)});
frame.setAttribute("referrerpolicy","no-referrer");
frame.src=${scriptText(source)};
document.body.append(frame);
})();</script></body></html>
""".trim()

internal sealed interface RelayMessage {
    /** The app says something. [active] is true right after a real tap inside it. */
    data class FromApp(val message: JsonElement, val active: Boolean) : RelayMessage

    /** The frame shows something other than the app now. */
    data object Navigated : RelayMessage

    /** No document that this server vouches for ever answered. */
    data object Unlinked : RelayMessage
}

/** Reads what arrived over the bridge. Null for everything the relay did not say itself. */
internal fun readRelayMessage(data: String?, secret: String, mainFrame: Boolean, origin: String, relayOrigin: String): RelayMessage? {
    if (data == null || !mainFrame || origin.trimEnd('/') != relayOrigin || data.length > MaxEnvelope) return null
    val envelope = parseJson(data).obj() ?: return null
    if (envelope["secret"].str() != secret) return null
    // Apart from the message, so nothing an app says can pass as the relay's own word.
    return when (envelope["stopped"].str()) {
        "navigated" -> RelayMessage.Navigated
        "unlinked" -> RelayMessage.Unlinked
        else -> RelayMessage.FromApp(envelope["message"] ?: return null, (envelope["active"] as? JsonPrimitive)?.takeIf { !it.isString }.bool() == true)
    }
}

/** How tall an app is in the conversation when it asks for [height]. */
internal fun mcpInlineHeight(height: Double): Int? =
    if (height.isFinite()) minOf(McpAppInlineMaxHeight, clampMcpAppHeight(height)) else null
