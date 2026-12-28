package dev.mako.vita.code.thread

import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** The object through which a rendered page talks to the app. */
internal const val PageBridge = "VitaPage"

/** Whether a page is larger than its frame, and so needs drags for itself. */
internal data class PageOverflow(val x: Boolean, val y: Boolean, val height: Int? = null)

internal data class PageImage(val src: String, val name: String)

internal data class PageImages(val images: List<PageImage>, val index: Int)

private const val OverflowType = "vita-page-overflow"
private const val OpenImageMethod = "t3/notifications/open-image"
private const val MaxImageName = 200

internal fun parseJson(text: String): JsonElement? = try {
    Json.parseToJsonElement(text)
} catch (_: SerializationException) {
    null
}

internal fun readOverflow(message: JsonElement?): PageOverflow? {
    val fields = message.obj()?.takeIf { it["type"].str() == OverflowType } ?: return null
    val height = fields["height"].long()?.takeIf { it in 1L..20_000L }?.toInt()
    return PageOverflow(fields["x"].bool() ?: return null, fields["y"].bool() ?: return null, height)
}

private val WebImage = Regex("^https?://", RegexOption.IGNORE_CASE)

/** Browsers look at the bytes of these, so a page can show them as pictures. */
private val UntypedData = setOf("", "application/octet-stream", "binary/octet-stream", "application/unknown")

private fun isPicture(src: String): Boolean {
    if (WebImage.containsMatchIn(src)) return true
    if (!src.startsWith("data:", ignoreCase = true)) return false
    val end = src.indexOfFirst { it == ';' || it == ',' }
    if (end < 0) return false
    val type = src.substring(5, end).trim().lowercase()
    return type.startsWith("image/") || type in UntypedData
}

private fun readImage(value: JsonElement?): PageImage? {
    val fields = value.obj() ?: return null
    val src = fields["src"].str()?.takeIf(::isPicture) ?: return null
    val name = fields["name"].str().orEmpty().trim().take(MaxImageName).dropLastWhile { it.isHighSurrogate() }
    return PageImage(src, name.ifEmpty { say(R.string.thread_image) })
}

/** The picture a reader tapped in a page, with the page's others when it names them. */
internal fun readImages(message: JsonElement?): PageImages? {
    val fields = message.obj()?.takeIf { it["jsonrpc"].str() == "2.0" && it["method"].str() == OpenImageMethod } ?: return null
    val params = fields["params"].obj() ?: return null
    val tapped = readImage(params) ?: return null
    val wanted = params["index"].long()?.toInt()
    val all = ArrayList<PageImage>()
    var at = -1
    params["images"].arr().orEmpty().forEachIndexed { position, entry ->
        val image = readImage(entry) ?: return@forEachIndexed
        if (position == wanted) at = all.size
        all += image
    }
    return if (at >= 0 && all[at].src == tapped.src) PageImages(all, at) else PageImages(listOf(tapped), 0)
}

/**
 * Takes away the margin that browsers give every page, so that one stands on the edges of the text around it. A margin
 * the page sets itself stays: this rule is weaker than any other but the browser's own.
 */
internal val FlushScript = """
(function(){
  var style=document.createElement("style");
  style.textContent=":where(body){margin:0}";
  (document.head||document.documentElement).appendChild(style);
})();
""".trimIndent()

/** Reports whenever the page starts or stops being larger than its frame. */
internal val OverflowScript = """
(function(){
  var last, previousWidth, previousHeight, previousBody;
  function report(){
    var root=document.documentElement,body=document.body;
    var x=Math.max(root.scrollWidth,body?body.scrollWidth:0)>window.innerWidth+1;
    var y=Math.max(root.scrollHeight,body?body.scrollHeight:0)>window.innerHeight+1;
    // A height change from the native frame itself must not feed back into vh-based pages.
    var size=body?Math.ceil(body.getBoundingClientRect().bottom+window.scrollY):0;
    var resized=previousWidth===window.innerWidth && previousHeight!==window.innerHeight;
    previousWidth=window.innerWidth;
    previousHeight=window.innerHeight;
    if(resized && !y)size=previousBody;
    if(y)size=Math.max(size,root.scrollHeight);
    previousBody=size;
    var now=x+","+y+","+size;
    if(now===last)return;
    last=now;
    $PageBridge.postMessage(JSON.stringify({type:"$OverflowType",x:x,y:y,height:size}));
  }
  report();
  if(window.ResizeObserver){
    var watch=new ResizeObserver(report);
    watch.observe(document.documentElement);
    if(document.body)watch.observe(document.body);
  }
  window.addEventListener("resize",report);
})();
""".trimIndent()

/**
 * Reports a tap on a picture together with the page's other pictures. Taps that the page handles
 * itself stay with it: links, buttons, cancelled clicks, and pictures that zoom in place.
 */
internal val ImageScript = """
(function(){
  var zooms=/^(?:transform|scale|(?:(?:min|max)-)?(?:width|height|inline-size|block-size))$/;
  function hidden(node){
    for(;node;node=node.parentElement||node.getRootNode().host)if(parseFloat(getComputedStyle(node).opacity)===0)return true;
    return false;
  }
  // A carousel's invisible slide can lie on top of the visible one.
  function touched(event){
    var target=event.composedPath()[0];
    if(!(target instanceof Element)||target.closest("a[href],button"))return null;
    if(!hidden(target))return target;
    if(target.closest("input,select,textarea,label")||(!event.detail&&!event.clientX&&!event.clientY))return null;
    function visible(root){
      return root.elementsFromPoint?root.elementsFromPoint(event.clientX,event.clientY).find(function(node){return !hidden(node);}):null;
    }
    var root=target.getRootNode();
    return visible(root)||(root!==document?visible(document):null);
  }
  function describe(image){return {src:image.currentSrc||image.src,name:image.alt||image.title||""};}
  window.addEventListener("click",function(event){
    if(!event.isTrusted||event.defaultPrevented||event.button!==0)return;
    var image=touched(event);
    if(!image||image.tagName!=="IMG"||image.closest("a[href],button"))return;
    var tapped=describe(image);
    if(!tapped.src)return;
    var before=image.getBoundingClientRect(),running=image.getAnimations();
    function open(again){
      if(again!==event)return;
      window.removeEventListener("click",open);
      if(event.defaultPrevented)return;
      var after=image.getBoundingClientRect();
      if(before.width!==after.width||before.height!==after.height)return;
      if(image.getAnimations().some(function(one){return running.indexOf(one)<0&&zooms.test(one.transitionProperty);}))return;
      var images=[],index=-1;
      Array.prototype.forEach.call(document.images,function(item){
        if(item.closest("a[href],button"))return;
        var entry=describe(item);
        if(!entry.src)return;
        if(item===image)index=images.length;
        images.push(entry);
      });
      $PageBridge.postMessage(JSON.stringify({jsonrpc:"2.0",method:"$OpenImageMethod",params:{src:tapped.src,name:tapped.name,images:images,index:index}}));
    }
    window.addEventListener("click",open);
    setTimeout(function(){window.removeEventListener("click",open);});
  },true);
})();
""".trimIndent()

/** The first visible frame may arrive before the browser has finished parsing the body. */
internal val PageScripts = """
(function(){
  function install(){
    $OverflowScript
    $ImageScript
  }
  if(document.readyState==="loading")document.addEventListener("DOMContentLoaded",install,{once:true});
  else install();
})();
""".trimIndent()
