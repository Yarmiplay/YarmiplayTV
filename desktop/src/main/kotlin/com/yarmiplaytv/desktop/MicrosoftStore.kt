package com.yarmiplaytv.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import com.yarmiplaytv.update.StoreUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/**
 * The Microsoft Store copy's updates. The Store says itself whether it has one for this PC: a version on the
 * download page can still be in certification there. [hasUpdate] is null when it can't be asked.
 */
internal class MicrosoftStore(private val hasUpdate: () -> Boolean? = ::storeHasUpdate) : StoreUpdates {
    override val name = "Microsoft Store"
    override val pageUrl = "ms-windows-store://pdp/?productid=$MS_STORE_ID"
    override suspend fun check(): Boolean? = runInterruptible(Dispatchers.IO) { hasUpdate() }
}

@Suppress("FunctionName")
private interface Combase : StdCallLibrary {
    fun RoInitialize(type: Int): Int
    fun RoUninitialize()
    fun WindowsCreateString(text: WString, length: Int, out: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer?): Int
    fun RoGetActivationFactory(className: Pointer, iid: Pointer, out: PointerByReference): Int
}

/**
 * StoreContext.GetDefault().GetAppAndOptionalStorePackageUpdatesAsync(), through its COM interfaces (the slots are
 * the order of the methods in the Windows SDK's windows.services.store.h). It only answers inside the Store
 * package; anywhere else, offline, or after [timeoutMillis], this is null.
 */
internal fun storeHasUpdate(timeoutMillis: Long = 30_000): Boolean? {
    if (!isWindows) return null
    val winRt = runCatching { Native.load("combase", Combase::class.java) }.getOrNull() ?: return null
    val initialized = winRt.RoInitialize(RO_INIT_MULTITHREADED) >= 0
    val held = ArrayList<Pointer>()
    fun get(obj: Pointer, slot: Int, vararg args: Any?): Pointer? {
        val out = PointerByReference()
        return if (hr(obj, slot, *args, out) < 0) null else out.value?.also(held::add)
    }
    try {
        val statics = activationFactory(winRt, "Windows.Services.Store.StoreContext", IID_STORE_CONTEXT_STATICS)?.also(held::add) ?: return null
        val context = get(statics, SLOT_GET_DEFAULT) ?: return null
        val operation = get(context, SLOT_GET_PACKAGE_UPDATES) ?: return null
        val info = get(operation, SLOT_QUERY_INTERFACE, guid(IID_ASYNC_INFO)) ?: return null
        if (!awaitCompleted(info, timeoutMillis)) return null
        val updates = get(operation, SLOT_GET_RESULTS) ?: return null
        val count = IntByReference()
        return if (hr(updates, SLOT_VECTOR_SIZE, count) < 0) null else count.value > 0
    } finally {
        held.asReversed().forEach(::release)
        if (initialized) winRt.RoUninitialize()
    }
}

private fun activationFactory(winRt: Combase, className: String, iid: String): Pointer? {
    val name = PointerByReference()
    if (winRt.WindowsCreateString(WString(className), className.length, name) < 0) return null
    try {
        val out = PointerByReference()
        return if (winRt.RoGetActivationFactory(name.value, guid(iid), out) < 0) null else out.value
    } finally {
        winRt.WindowsDeleteString(name.value)
    }
}

/** Whether the operation behind [info] finished in time; it's cancelled when it didn't, or on an interrupt. */
private fun awaitCompleted(info: Pointer, timeoutMillis: Long): Boolean {
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    val status = IntByReference()
    var running = true
    try {
        while (System.nanoTime() < deadline) {
            if (hr(info, SLOT_ASYNC_STATUS, status) < 0) return false
            if (status.value != ASYNC_STARTED) {
                running = false
                return status.value == ASYNC_COMPLETED
            }
            Thread.sleep(50)
        }
        return false
    } finally {
        if (running) hr(info, SLOT_ASYNC_CANCEL)
    }
}

private const val RO_INIT_MULTITHREADED = 1
private const val IID_STORE_CONTEXT_STATICS = "9C06EE5F-15C0-4E72-9330-D6191CEBD19C"
private const val IID_ASYNC_INFO = "00000036-0000-0000-C000-000000000046"
private const val SLOT_QUERY_INTERFACE = 0
/** IStoreContextStatics.GetDefault. */
private const val SLOT_GET_DEFAULT = 6
/** IStoreContext.GetAppAndOptionalStorePackageUpdatesAsync. */
private const val SLOT_GET_PACKAGE_UPDATES = 23
/** IAsyncInfo.get_Status and Cancel. */
private const val SLOT_ASYNC_STATUS = 7
private const val SLOT_ASYNC_CANCEL = 9
private const val ASYNC_STARTED = 0
private const val ASYNC_COMPLETED = 1
/** IAsyncOperation.GetResults, and the size of the IVectorView it returns. */
private const val SLOT_GET_RESULTS = 8
private const val SLOT_VECTOR_SIZE = 7
