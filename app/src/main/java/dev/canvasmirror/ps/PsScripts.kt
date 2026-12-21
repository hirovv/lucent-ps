package dev.canvasmirror.ps

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** What Photoshop reports about the active canvas along with each picture. */
data class CanvasInfo(
    val id: Int,
    val name: String,
    val width: Int,
    val height: Int,
    val profile: String,
    /** Size of the picture relative to the canvas; 1 is actual pixels. */
    val resolution: Float,
    /** The highest [resolution] that the size limits allow for this canvas. */
    val maxResolution: Float,
)

/** Scripts run inside Photoshop. They only read; none of them changes a document. */
object PsScripts {
    const val PING = "'ok'"

    /** Answers with the computer's name, or with nothing where the system does not provide one. */
    const val NAME = "(function () { try { return 'name ' + (\$.getenv('COMPUTERNAME') || ''); } " +
        "catch (e) { return 'name '; } })()"

    fun parseName(text: String) = text.removePrefix("name ").filterNot(Char::isISOControl).trim().take(40)

    const val JPEG = 1
    const val PIXMAP = 2

    val EVENTS = listOf("documentChanged", "currentDocumentChanged", "closedDocument")

    fun subscribe(event: String) = """(function () {
        var d = new ActionDescriptor();
        d.putClass(stringIDToTypeID('eventIDAttr'), stringIDToTypeID('$event'));
        executeAction(stringIDToTypeID('networkEventSubscribe'), d, DialogModes.NO);
        return 'ok';
    })()"""

    /**
     * Sends the active canvas and describes it, in one round trip. The picture is large enough
     * to fill [viewWidth] x [viewHeight] and to show the canvas at [scale], but never enlarged.
     *
     * Properties are read one by one: reading the whole document descriptor is slow with many
     * layers, and Photoshop does not respond meanwhile.
     */
    fun frame(viewWidth: Int, viewHeight: Int, scale: Float, format: Int, maxPixels: Int, maxSide: Int) =
        """(function () {
        var view = [$viewWidth, $viewHeight], scale = $scale, format = $format, limit = [$maxPixels, $maxSide];
        function id(s) { return stringIDToTypeID(s); }
        function q(s) {
            return '"' + String(s).replace(/[\x00-\x1f]/g, ' ').replace(/\\/g, '\\\\').replace(/"/g, '\\"') + '"';
        }
        if (!app.documents.length) return '{"sent":false}';
        function read(name) {
            var ref = new ActionReference();
            ref.putProperty(id('property'), id(name));
            ref.putEnumerated(id('document'), id('ordinal'), id('targetEnum'));
            var d = executeActionGet(ref);
            return { value: d.getUnitDoubleValue(id(name)), unit: typeIDToStringID(d.getUnitDoubleType(id(name))) };
        }
        var dpi = read('resolution').value;
        function px(name) {
            var v = read(name);
            return Math.round(v.unit === 'pixelsUnit' ? v.value : v.value * dpi / 72);
        }
        var w = px('width'), h = px('height'), doc = app.activeDocument, profile = '';
        try { profile = doc.colorProfileName; } catch (e) {}
        var most = Math.min(1, Math.sqrt(limit[0] / (w * h)), limit[1] / w, limit[1] / h);
        var s = Math.min(most, Math.max(scale, Math.min(view[0] / w, view[1] / h)));
        var d = new ActionDescriptor();
        d.putInteger(id('width'), Math.max(1, Math.round(w * s)));
        d.putInteger(id('height'), Math.max(1, Math.round(h * s)));
        d.putInteger(id('format'), format);
        executeAction(id('sendDocumentThumbnailToNetworkClient'), d, DialogModes.NO);
        return '{"sent":true,"id":' + doc.id + ',"name":' + q(doc.name) + ',"width":' + w + ',"height":' + h +
            ',"profile":' + q(profile) + ',"resolution":' + s + ',"max":' + most + '}';
    })()"""

    fun sent(text: String) = text.startsWith("{\"sent\":true")

    fun parseInfo(text: String): CanvasInfo? {
        if (!sent(text)) return null
        return try {
            read(JSONObject(text))
        } catch (e: JSONException) {
            throw IOException("Could not read the canvas description", e)
        }
    }

    private fun read(json: JSONObject): CanvasInfo {
        val info = CanvasInfo(
            id = json.getInt("id"),
            name = json.getString("name"),
            width = json.getInt("width"),
            height = json.getInt("height"),
            profile = json.getString("profile"),
            resolution = json.getDouble("resolution").toFloat(),
            maxResolution = json.getDouble("max").toFloat(),
        )
        if (info.width <= 0 || info.height <= 0) throw IOException("Canvas without a size")
        return info
    }
}
