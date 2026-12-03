package rocks.gorjan.gokixp

import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.net.Uri
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.provider.Settings
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.SoundPool
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.EditText
import android.widget.VideoView
import android.text.TextWatcher
import android.text.Editable
import android.view.inputmethod.InputMethodManager
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.BackEventCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GestureDetectorCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import rocks.gorjan.gokixp.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import androidx.core.net.toUri
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import androidx.core.view.isNotEmpty
import kotlin.math.abs
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.text.SpannableString
import android.util.LruCache
import android.content.ComponentCallbacks2
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.SpannableStringBuilder
import android.text.style.ClickableSpan
import android.text.style.RelativeSizeSpan
import android.text.style.SuperscriptSpan
import android.text.util.Linkify
import java.io.File
import java.io.InputStream
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import rocks.gorjan.gokixp.wp81.WP81Settings
import rocks.gorjan.gokixp.wp81.CUSTOM_ICONS_KEY
import rocks.gorjan.gokixp.wp81.DESKTOP_CUSTOM_ICON_KEYS
import java.net.HttpURLConnection
import java.net.URL
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.core.view.isEmpty
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.FoldingFeature
import kotlinx.coroutines.flow.collectLatest

// The address book, Phone and Messaging as windows on the shell: opening each, and the
// errands between them. Split out of MainActivity, whose members these are.

/**
 * Opens People - the phone's address book.
 *
 * Full-screen and chromeless like Zune and News, and one window only: there is one
 * address book, and a second copy of this open somewhere else would be a second view
 * of it that disagrees with the first the moment either one saves anything.
 *
 * The permission is not demanded here. The app opens either way and says what it is
 * missing and offers to ask for it, which is the only honest order to do this in.
 *
 * [contact] opens straight onto somebody's card, which is how Phone and Messaging
 * reach a person: neither of them has a card of its own any more, and both have rows
 * that are about somebody rather than about a call or a conversation.
 *
 * [returnTo] is the window that asked, and backing out of the card or the editor goes
 * back to it rather than down into the rest of the address book. See
 * [PeopleApp.beginVisit][rocks.gorjan.gokixp.apps.people.PeopleApp.beginVisit].
 */
internal fun MainActivity.showPeopleDialog(
    contact: rocks.gorjan.gokixp.wp81.PeopleStore.Contact? = null,
    newContactNumber: String? = null,
    returnTo: String? = null,
    search: Boolean = false
) {
    // The book is a section of Phone now: People opened on its own account - the tile,
    // the app list, a search - is Phone on its contacts. Only an errand (somebody's
    // card, a new contact) still opens People's own pages, and goes back when done.
    if (contact == null && newContactNumber == null) {
        showPhoneDialog()
        phoneAppInstance?.let { phone ->
            // After the window has a size, for a freshly opened one.
            window.decorView.post { phone.showContacts(search) }
        }
        return
    }
    val errand = returnTo != null && (contact != null || newContactNumber != null)
    if (floatingWindowManager.findAndFocusWindow("system.people")) {
        val people = peopleAppInstance
        // People was already open, with whatever the user had it on. It stays open
        // when the errand is done; the asking window is simply put back in front.
        if (errand) people?.beginVisit { returnFromPeople(returnTo!!, closePeople = false) }
        else people?.forgetVisit()
        contact?.let { people?.showProfile(it) }
        newContactNumber?.let { people?.showNewContact(it) }
        if (search) people?.startSearch()
        return
    }

    val windowsDialog = createThemedWindowsDialog()
    windowsDialog.windowIdentifier = "system.people"

    val people = rocks.gorjan.gokixp.apps.people.PeopleApp(
        context = this,
        palette = rocks.gorjan.gokixp.wp81.WP81Palette.from(themeManager),
        onRequestPermissions = { permissions ->
            androidx.core.app.ActivityCompat.requestPermissions(
                this, permissions, MainActivity.PEOPLE_PERMISSION_REQUEST_CODE)
        },
        onNotify = { title, message -> showNotification(title, message) },
        photoPicker = peoplePhotoPickerLauncher,
        onShowThread = { number -> showMessagingDialog(address = number) }
    )
    peopleAppInstance = people
    // The address book is the search this key was made for. See refreshWP81SearchOffer.
    people.onSearchOfferChanged = { refreshWP81SearchOffer() }

    val view = people.createView()
    windowsDialog.setContentView(view)
    windowsDialog.setBorderless()
    windowsDialog.setSaveState(false)
    windowsDialog.setMaximizable(true)
    windowsDialog.setTaskbarIcon(R.drawable.wp81_glyph_people)
    windowsDialog.setTitle("People")
    windowsDialog.setOnCloseListener {
        peopleAppInstance = null
        // The wall on Start is the same address book. Anything added, starred or
        // deleted in here has to reach it, and the way out of the app is the moment
        // to say so. So do the other two programs that put names to numbers: a
        // caller saved from the call history came in here to be saved, and should not
        // still be offered as "add contact" when the history is looked at again.
        refreshWP81People(force = true)
        phoneAppInstance?.refresh()
        messagingAppInstance?.refresh()
    }
    windowsDialog.setContextMenuView(contextMenu)
    floatingWindowManager.showWindow(windowsDialog)
    turnWP81PageIn(view)
    // After the window, because the card is a page inside it and there has to be
    // something for it to be a page over.
    //
    // Opened for nothing but this errand, so it closes again when the errand is over:
    // a People window left behind Phone on the whole book is a window nobody opened.
    if (errand) people.beginVisit { returnFromPeople(returnTo!!, closePeople = true) }
    contact?.let { people.showProfile(it) }
    newContactNumber?.let { people.showNewContact(it) }
    // After the page has turned in, so the band opens on a laid-out list.
    if (search) view.post { people.startSearch() }
}

/**
 * The end of an errand in People: back to the window that sent the user there.
 *
 * [closePeople] where People was opened for it, which also re-reads Phone and Messaging
 * through its close listener - somebody may just have been saved. Where People was
 * already open it is left as it was and the two are re-read here instead.
 */
internal fun MainActivity.returnFromPeople(returnTo: String, closePeople: Boolean) {
    if (closePeople) {
        floatingWindowManager.findWindowByIdentifier("system.people")?.closeWindow()
    } else {
        phoneAppInstance?.refresh()
        messagingAppInstance?.refresh()
    }
    floatingWindowManager.findAndFocusWindow(returnTo)
}

/**
 * Opens Phone - the speed dial, the call log and the keypad.
 *
 * One window, on the same terms as People and for the same reason. The three ways in
 * besides the app list all land here: the tile, this app's own missed-call
 * notification, and an `ACTION_DIAL` from anywhere on the phone.
 *
 * A person reached from inside it opens People, and a conversation opens Messaging.
 * They are three programs now, and a program that drew somebody else's page inside its
 * own window would be the split undone.
 */
/**
 * People's own pages - a card, the editor - inside the Phone window.
 *
 * People is built as usual and its view handed to Phone, which lays it over its
 * sections. People is told the page is an errand, so backing out of the card ends it,
 * and Phone takes its window back. It is also the People the gallery answers to while
 * it is up, for a contact's picture.
 */
internal fun MainActivity.openPeopleInPhone(open: (rocks.gorjan.gokixp.apps.people.PeopleApp) -> Unit) {
    val phone = phoneAppInstance ?: return
    val people = rocks.gorjan.gokixp.apps.people.PeopleApp(
        context = this,
        palette = rocks.gorjan.gokixp.wp81.WP81Palette.from(themeManager),
        onRequestPermissions = { permissions ->
            androidx.core.app.ActivityCompat.requestPermissions(
                this, permissions, MainActivity.PEOPLE_PERMISSION_REQUEST_CODE)
        },
        onNotify = { title, message -> showNotification(title, message) },
        photoPicker = peoplePhotoPickerLauncher,
        onShowThread = { number -> showMessagingDialog(address = number) }
    )
    val view = people.createView()
    val previous = peopleAppInstance
    peopleAppInstance = people
    phone.showGuest(
        view,
        onBack = { people.handleBack() },
        onClosed = {
            if (peopleAppInstance === people) peopleAppInstance = previous
            refreshWP81People(force = true)
        }
    )
    people.beginVisit { phone.closeGuest() }
    open(people)
}

internal fun MainActivity.showPhoneDialog() {
    // Opening Phone is seeing the missed calls, however it was opened. This used to
    // happen only on the way in from the notification, so a call missed and then looked
    // at from the tile stayed in the shade and on the tile. Before the early return,
    // because bringing a window that is already open to the front is opening it too.
    rocks.gorjan.gokixp.apps.phone.MissedCallReceiver.clear(this)

    if (floatingWindowManager.findAndFocusWindow("system.phone")) {
        // A window that was left open is showing whatever the log said when it was
        // last read, which on a launcher can be days ago. Opening Phone is asking to
        // see the calls, and the answer should not be the ones from before the call
        // the user opened it about. Its own watch covers the window that is on screen
        // while a call comes in; this covers the one that was buried behind Start.
        phoneAppInstance?.refresh()
        return
    }

    val windowsDialog = createThemedWindowsDialog()
    windowsDialog.windowIdentifier = "system.phone"

    val phone = rocks.gorjan.gokixp.apps.phone.PhoneApp(
        context = this,
        palette = rocks.gorjan.gokixp.wp81.WP81Palette.from(themeManager),
        onRequestPermissions = { permissions ->
            androidx.core.app.ActivityCompat.requestPermissions(
                this, permissions, MainActivity.PEOPLE_PERMISSION_REQUEST_CODE)
        },
        onNotify = { title, message -> showNotification(title, message) },
        onBecomeDialer = { requestDialerRole() },
        // Somebody's card and the editor are People's pages, put up inside Phone rather
        // than in a window of their own - see openPeopleInPhone.
        onShowContact = { person -> openPeopleInPhone { it.showProfile(person) } },
        onNewContact = { number -> openPeopleInPhone { it.showNewContact(number) } },
        onShowThread = { number -> showMessagingDialog(address = number) }
    )
    phoneAppInstance = phone
    // Phone stands on the same address book People does, on the contacts section of
    // its panorama - so the key searches it in here too. See refreshWP81SearchOffer.
    phone.onSearchOfferChanged = { refreshWP81SearchOffer() }

    val view = phone.createView()
    windowsDialog.setContentView(view)
    windowsDialog.setBorderless()
    windowsDialog.setSaveState(false)
    windowsDialog.setMaximizable(true)
    windowsDialog.setTaskbarIcon(R.drawable.wp81_glyph_phone)
    windowsDialog.setTitle("Phone")
    windowsDialog.setOnCloseListener {
        phoneAppInstance = null
        // Somebody starred or unstarred on the favourites wall is the same book the
        // People tile is a mosaic of.
        refreshWP81People(force = true)
    }
    windowsDialog.setContextMenuView(contextMenu)
    floatingWindowManager.showWindow(windowsDialog)
    turnWP81PageIn(view)
}

/**
 * Opens Messaging - the conversations, and one of them if the caller named a number.
 *
 * [address] and [draft] are how everything else on the phone asks for this: a
 * notification tapped, an `sms:` link followed, a share sheet that picked the messaging
 * app before it picked a person. Handed to the app after its window is up, because a
 * conversation is a page inside it.
 */
internal fun MainActivity.showMessagingDialog(address: String? = null, draft: String? = null) {
    if (floatingWindowManager.findAndFocusWindow("system.messaging")) {
        messagingAppInstance?.showMessages(address, draft)
        return
    }

    val windowsDialog = createThemedWindowsDialog()
    windowsDialog.windowIdentifier = "system.messaging"

    val messaging = rocks.gorjan.gokixp.apps.messaging.MessagingApp(
        context = this,
        palette = rocks.gorjan.gokixp.wp81.WP81Palette.from(themeManager),
        onRequestPermissions = { permissions ->
            androidx.core.app.ActivityCompat.requestPermissions(
                this, permissions, MainActivity.PEOPLE_PERMISSION_REQUEST_CODE)
        },
        onNotify = { title, message -> showNotification(title, message) },
        onBecomeMessenger = { requestSmsRole() },
        onShowContact = { person ->
            showPeopleDialog(contact = person, returnTo = "system.messaging")
        },
        onNewContact = { number ->
            showPeopleDialog(newContactNumber = number, returnTo = "system.messaging")
        }
    )
    messagingAppInstance = messaging

    val view = messaging.createView()
    windowsDialog.setContentView(view)
    windowsDialog.setBorderless()
    windowsDialog.setSaveState(false)
    windowsDialog.setMaximizable(true)
    windowsDialog.setTaskbarIcon(R.drawable.wp81_glyph_message_smiley)
    windowsDialog.setTitle("Messaging")
    windowsDialog.setOnCloseListener { messagingAppInstance = null }
    windowsDialog.setContextMenuView(contextMenu)
    floatingWindowManager.showWindow(windowsDialog)
    turnWP81PageIn(view)
    messaging.showMessages(address, draft)
}
