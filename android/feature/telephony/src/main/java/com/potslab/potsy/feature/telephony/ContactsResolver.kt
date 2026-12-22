package com.potslab.potsy.feature.telephony

import android.Manifest
import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import com.potslab.potsy.core.model.CallParty

/** Определение имени/контакта входящего номера через ContactsContract.PhoneLookup. */
object ContactsResolver {
    fun resolveParty(context: Context, number: String?): CallParty {
        val normalizedNumber = number?.trim()?.takeIf { it.isNotEmpty() }
        val fallback = CallParty(name = normalizedNumber ?: "Неизвестный номер", number = normalizedNumber)
        if (normalizedNumber == null) return fallback
        if (!TelephonyPermissions.has(context, Manifest.permission.READ_CONTACTS)) return fallback
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(normalizedNumber))
            val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.CONTACT_ID)
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use fallback
                val name = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: fallback.name
                val contactId = if (cursor.columnCount > 1) cursor.getString(1) else null
                CallParty(name = name, number = normalizedNumber, contactId = contactId)
            } ?: fallback
        }.getOrDefault(fallback)
    }
}
