// Hiral - [AI-10] OpenAI ChatGPT Add admin owner removal flow
// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Reads accounts and coordinates authenticated profile creation and updates.
package com.example.zephyrcampsites
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import com.google.android.gms.tasks.Tasks
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.storage
import com.google.firebase.storage.StorageMetadata
import java.util.Date
import java.util.UUID
import android.net.Uri
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

/**
 * Model class for accounts. Reads/Writes the "accounts" Firestore collection.
 *
 * Device identification (US 01.09.01) uses a persistent anonymous Firebase Auth sign-in for
 * the app installation, not a hardware identifier such as ANDROID_ID. The profile ID is
 * auth_<uid>. The sign-in survives app restarts and updates, so the entrant is recognized
 * without a login. Uninstalling the app or clearing its data starts a new installation with a
 * new, separate profile. An earlier profile can be relinked by an operator, as described in
 * FIREBASE-ROLLOUT.md.
 *
 * @param database Optional database used by local emulator tests.
 * @param storage Optional Storage instance used by local emulator tests.
 * @param auth Optional Firebase Auth instance used by local emulator tests.
 * **/

open class AccountsModel(
    private val database: FirebaseFirestore? = null,
    private val storage: FirebaseStorage? = null,
    // AI Citation [AI-46] Anthropic, Claude Code, injectable Auth for device profile tests. See the AI Documentation.
    private val auth: FirebaseAuth? = null
) {
    private val firestore by lazy { database ?: Firebase.firestore }
    private val functions by lazy { FirebaseFunctions.getInstance() }
    private val accounts by lazy { firestore.collection("accounts") } // connecting to firestore

    private companion object {
        private var startupSignIn: Task<FirebaseUser>? = null
        private var startupAuth: FirebaseAuth? = null

        /**
         * Shares an in-flight sign-in when the activity is recreated during startup.
         *
         * @param auth Firebase Auth instance to sign in with.
         * @return The saved user, or a new anonymous user on first launch.
         */
        @Synchronized
        fun authenticate(auth: FirebaseAuth): Task<FirebaseUser> {
            auth.currentUser?.let { return Tasks.forResult(it) }
            // Only share a sign-in started with the same Auth instance.
            startupSignIn?.takeUnless { it.isComplete || startupAuth !== auth }?.let { return it }
            return auth.signInAnonymously()
                .onSuccessTask { Tasks.forResult(checkNotNull(it.user)) }
                .also {
                    startupSignIn = it
                    startupAuth = auth
                }
        }
    }

    /**
     ** Retrieves an account using its Firebase Auth profile ID.
     * @param deviceID Firebase Auth profile ID.
     * @param onResult Returns the account, or null if not found
     * @param onError Called if Firestore cannot read the document
     */

    fun getAccount(deviceID: String, onResult: (Account?) -> Unit, onError: (Exception) -> Unit) {
        accounts.document(deviceID).get()
            .addOnSuccessListener { onResult(readAccount(it)) }
            .addOnFailureListener(onError)
    }

    /** Decodes a saved account, including profiles created before preference settings. */
    private fun readAccount(document: DocumentSnapshot): Account? {
        if (!document.exists()) {
            return null
        }
        return Account(
            document.id,
            ownerPrivilegesRevoked = document.get("ownerPrivilegesRevoked") == true,
        ).apply {
            userType = storedProfileRoles(document.get("userType"))
            name = document.getString("name") ?: ""
            email = document.getString("email") ?: ""
            phoneNumber = document.getString("phoneNumber") ?: ""
            notificationsEnabled = document.getBoolean("notificationsEnabled") ?: true
            imagePath = document.getString("imagePath") ?: ""
            compressedImage = document.getString("compressedImage") ?: ""
            pendingImageDeletion = document.getString("pendingImageDeletion").orEmpty()
            imageUploadedAt = (document.get("imageUploadedAt") as? com.google.firebase.Timestamp)?.toDate()
        }
    }

    // AI Citation [AI-39] (Bhav Saluja)
    // OpenAI, Codex, Firebase Auth startup follow-up, 2026-11-27. See the team AI Documentation Google Doc.
    /**
     * Creates or loads the authenticated user's own profile.
     * @param onResult Called with the profile at auth_<uid>.
     * @param onError Called if sign-in or profile initialization fails.
     */
    fun getOrCreateAccount(onResult: (Account) -> Unit, onError: (Exception) -> Unit) {
        authenticate(auth ?: FirebaseAuth.getInstance())
            .onSuccessTask { user ->
                user.getIdToken(true).onSuccessTask { token ->
                    loadOrCreateProfile("auth_" + user.uid, token.claims["admin"] == true)
                }
            }
            .addOnSuccessListener(onResult)
            .addOnFailureListener(onError)
    }

    /** Loads a verified profile or creates a new Auth-owned profile atomically. */
    private fun loadOrCreateProfile(accountId: String, isAdmin: Boolean): Task<Account> {
        val profile = accounts.document(accountId)
        return firestore.runTransaction { transaction ->
            val document = transaction.get(profile)
            val saved = readAccount(document)
            val account = saved ?: Account(accountId)
            if (saved == null) {
                // [AI-02] OpenAI, ChatGPT, account field mapping.
                transaction.set(profile, mapOf(
                    "id" to account.id,
                    "userType" to account.userType,
                    "notificationsEnabled" to account.notificationsEnabled
                ))
            }
            // Hiral - [AI-07] OpenAI, ChatGPT, Making changes for Admin Rating deletion and granting auth admin access to a specific user.
            account.withVerifiedAdminRole(isAdmin)
        }
    }

    /** Retrieves just the public owner name for a campsite. */
    fun getCampsiteOwnerName(
        campsiteId: String, onResult: (String?) -> Unit, onError: (Exception) -> Unit
    ) {
        functions.getHttpsCallable("getAccountDisplayName").call(mapOf("campsiteId" to campsiteId))
            .addOnSuccessListener { onResult((it.data as? Map<*, *>)?.get("name") as? String) }
            .addOnFailureListener(onError)
    }

    /**
     * Updates personal information of an existing account.
     * @param account Account containing the updated details
     * @param onSuccess Called when Firestore saves the changes
     * @param onError called if the update fails
     * **/
    open fun updateAccount(
        account: Account,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        val updatedData = hashMapOf<String, Any>(
            "name" to account.name,
            "email" to account.email,
            "phoneNumber" to account.phoneNumber
        )
        accounts.document(account.id) //chooses which account to update
            .update(updatedData) //updates the specified field
            .addOnSuccessListener{
                onSuccess()
            }
            .addOnFailureListener{exception ->
                onError(exception)
            }
    }

    // AI Citation [AI-23-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
    /** Deletes one JPEG. A previous successful delete also satisfies a retry. */
    internal open fun deleteProfileObject(path: String): Task<Void?> {
        val result = TaskCompletionSource<Void?>()
        FirebaseConnector("accounts", firestore).removeImage(
            path, storage ?: Firebase.storage, { result.setResult(null) }, result::setException
        )
        return result.task
    }

    /** Finishes a previously committed change without touching the current photo. */
    fun retryProfileImageCleanup(account: Account, onSuccess: () -> Unit, onError: (Exception) -> Unit) {
        val path = account.pendingImageDeletion
        if (path.isBlank()) {
            onSuccess()
            return
        }
        val ref = accounts.document(account.id)
        deleteProfileObject(path).onSuccessTask {
            firestore.runTransaction { transaction ->
                if (transaction.get(ref).getString("pendingImageDeletion") == path) {
                    transaction.update(ref, "pendingImageDeletion", FieldValue.delete())
                }
            }
        }.addOnSuccessListener {
            account.pendingImageDeletion = ""
            onSuccess()
        }.addOnFailureListener(onError)
    }

    // AI Citation [AI-21-Bhav]
    // OpenAI, Codex, 2026-11-29. Uploads compressed profile photos and replaces saved paths.
    // See Bhav's entry in the team AI Documentation Google Doc.
    /**
     * Uploads an entrant's compressed JPEG and saves its Storage path in Firestore.
     * Supports adding and replacing an existing profile image.
     *
     * @param context Android application context.
     * @param account Account whose image is being updated.
     * @param imageUri URI of the selected image.
     * @param onSuccess Called when the image is saved.
     * @param onError Called if compression or saving fails.
     */

    open fun updateOwnProfileImage(
        context: Context,
        account: Account,
        imageUri: Uri,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val jpeg = ImageCompressionUtil.compressJpeg(context.applicationContext, imageUri)
                val path = "profile_images/${account.id}/${UUID.randomUUID()}.jpg"
                val image = (storage ?: Firebase.storage).reference.child(path)
                val metadata = StorageMetadata.Builder().setContentType("image/jpeg").build()
                image.putBytes(jpeg, metadata)
                    .addOnSuccessListener { result ->
                        val uploadedAt = result.metadata?.creationTimeMillis
                            ?.takeIf { it > 0 }?.let(::Date)
                        saveProfileImageReference(account, path, uploadedAt)
                            .addOnSuccessListener { oldPath ->
                                account.compressedImage = ""
                                account.imagePath = path
                                account.imageUploadedAt = uploadedAt
                                account.pendingImageDeletion = oldPath
                                retryProfileImageCleanup(account, onSuccess, onError)
                            }
                            .addOnFailureListener { exception ->
                                deleteProfileObject(path).addOnCompleteListener { rollback ->
                                    rollback.exception?.let(exception::addSuppressed)
                                    onError(exception)
                                }
                            }
                    }
                    .addOnFailureListener(onError)
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                onError(exception)
            }
        }
    }

    /** Swaps the saved image and returns the replaced path for Storage cleanup. */
    private fun saveProfileImageReference(
        account: Account,
        path: String,
        uploadedAt: Date?
    ): Task<String> = firestore.runTransaction { transaction ->
        val ref = accounts.document(account.id)
        val previous = transaction.get(ref)
        check(previous.getString("pendingImageDeletion").isNullOrBlank()) {
            "Retry the previous photo cleanup first."
        }
        val oldPath = previous.getString("imagePath").orEmpty()
        check(oldPath == account.imagePath &&
            previous.getString("compressedImage").orEmpty() == account.compressedImage) {
            "Your profile photo changed. Reopen the profile and try again."
        }
        val fields = mutableMapOf<String, Any>(
            "compressedImage" to "", "imagePath" to path,
            "imageUploadedAt" to (uploadedAt ?: FieldValue.delete())
        )
        if (oldPath.isNotBlank()) {
            fields["pendingImageDeletion"] = oldPath
        }
        transaction.update(ref, fields)
        oldPath
    }


    /**
     * Removes the entrant's profile image and restores
     * the default profile icon.
     *
     * @param account Account whose image is being removed.
     * @param onSuccess Called when the image is removed.
     * @param onError Called if the operation fails.
     */

    open fun removeOwnProfileImage(
        account: Account,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (account.compressedImage.isBlank() &&
            account.imagePath.isBlank()
        ) {
            onError(
                IllegalArgumentException("No profile image exists.")
            )
            return
        }

        saveProfileImageReference(account, path = "", uploadedAt = null)
            .addOnSuccessListener { oldPath ->
                account.compressedImage = ""
                account.imagePath = ""
                account.imageUploadedAt = null
                account.pendingImageDeletion = oldPath
                retryProfileImageCleanup(account, onSuccess, onError)
            }
            .addOnFailureListener(onError)
    }

    /**
     * Saves the notification preference without changing other account fields.
     *
     * @param deviceId Firebase Auth profile ID.
     * @param enabled Whether the account may receive notifications.
     * @param onSuccess Called after the preference is saved.
     * @param onError Called if the preference cannot be saved.
     */
    open fun updateNotificationPreference(
        deviceId: String,
        enabled: Boolean,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        accounts.document(deviceId).update("notificationsEnabled", enabled)
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { onError(it) }
    }

    /**
     * Loads the account IDs with the current Firebase Auth administrator claim.
     *
     * @param onSuccess Receives the administrator account IDs.
     * @param onError Receives a callable error.
     */
    internal fun loadAdminAccountIds(
        onSuccess: (Set<String>) -> Unit,
        onError: (Exception) -> Unit,
    ) {
        functions.getHttpsCallable("manageAdminRoles").call()
            .addOnSuccessListener { result ->
                val ids = result.data as? List<*>
                if (ids == null) {
                    onError(IllegalStateException("Unable to read administrator roles."))
                } else {
                    onSuccess(ids.filterIsInstance<String>().toSet())
                }
            }
            .addOnFailureListener(onError)
    }

    /**
     * Requests a verified change to the target account's administrator role.
     *
     * @param accountId Target Firestore account ID.
     * @param enabled Whether to grant the role.
     * @param onSuccess Called after both stores have been updated.
     * @param onError Receives a callable error.
     */
    internal fun setAdminRole(
        accountId: String,
        enabled: Boolean,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit,
    ) {
        functions.getHttpsCallable("manageAdminRoles")
            .call(mapOf("accountId" to accountId, "enabled" to enabled))
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener(onError)
    }

    /**
     * Observes registered profiles without requiring manual refresh.
     *
     * @param onSuccess Receives the latest profiles.
     * @param onError Receives a loading error.
     * @return Listener that the caller must remove when leaving the screen.
     */
    open fun observeAccounts(
        onSuccess: (List<Account>) -> Unit,
        onError: (Exception) -> Unit,
    ): ListenerRegistration {
        return accounts.addSnapshotListener { snapshot, error ->
            if (error != null) {
                onError(error)
            } else {
                onSuccess(
                    snapshot?.documents.orEmpty().mapNotNull(::readAccount)
                )
            }
        }
    }

    /**
     * Watches the moderation flags used to hide listings and disable owner mode.
     *
     * @param onSuccess Receives the current set of revoked owners.
     * @param onError Called if Firestore closes the listener with an error.
     * @return Listener registration to remove when no longer needed.
     */
    fun observeOwnerRevocations(
        onSuccess: (Set<String>) -> Unit,
        onError: (Exception) -> Unit,
    ): ListenerRegistration =
        firestore.collection("revokedCampsiteOwners").addSnapshotListener { snapshot, error ->
            if (error != null) {
                onError(error)
            } else if (snapshot != null) {
                onSuccess(snapshot.documents.mapTo(mutableSetOf()) { it.id })
            }
        }

    /** Requests a server-verified owner revocation and audit entry. */
    open fun removeOwnerPrivileges(
        ownerId: String,
        reason: String,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit,
    ) {
        functions.getHttpsCallable("removeOwnerPrivileges")
            .call(mapOf("ownerId" to ownerId, "reason" to reason))
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener(onError)
    }

    open fun hasActiveReservations(
        accountId: String,
        onResult: (Boolean) -> Unit,
        onError: (Exception) -> Unit
    ) {
        if (accountId.isBlank() || '/' in accountId) {
            onError(IllegalArgumentException("Invalid account ID."))
            return
        }

        firestore.collection("reservation")
            .whereEqualTo("accountId", accountId)
            .get(Source.SERVER)
            .addOnSuccessListener { snapshot ->
                val now = System.currentTimeMillis()
                val hasActive = snapshot.documents.any { document ->
                    val cancelled = document.getBoolean("cancelled") == true
                    val checkoutTime = document.getTimestamp("bookedPeriodEnd")?.toDate()?.time
                    !cancelled && (checkoutTime == null || checkoutTime > now)
                }
                onResult(hasActive)
            }
            .addOnFailureListener { exception -> onError(exception) }
    }

    // AI Citation [AI-12]. OpenAI, ChatGPT, Firestore cleanup and reservation handling.
    // AI Citation [AI-39] (Bhav Saluja). Verified profile deletion. See the team AI documentation.
    /**
     * Deletes the verified entrant profile and releases its dependent records.
     * @param accountId Original account ID, matching the Firebase UID.
     * @param onSuccess Called after the transaction commits.
     * @param onError Called if the profile and cleanup cannot be removed together.
     */
    open fun deleteOwnAccount(
        accountId: String, onSuccess: () -> Unit, onError: (Exception) -> Unit
    ) {
        deleteAccountWithCleanup(accountId, onSuccess, onError)
    }

    /**
     * Removes another profile and dependent records using verified administrator access.
     * @param targetAccount Profile to remove.
     * @param adminId Current administrator's account ID.
     * @param onSuccess Called after the transaction commits.
     * @param onError Called if authorization or cleanup fails.
     */
    open fun deleteAccount(
        targetAccount: Account, adminId: String, onSuccess: () -> Unit, onError: (Exception) -> Unit
    ) {
        deleteAccountWithCleanup(targetAccount.id, onSuccess, onError)
    }

    private fun deleteAccountWithCleanup(
        accountId: String, onSuccess: () -> Unit, onError: (Exception) -> Unit
    ) {
        functions.getHttpsCallable("deleteProfile").call(mapOf("accountId" to accountId))
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener(onError)
    }

    /**
     * Removes the selected profile image without deleting the profile or clearing a newer image.
     *
     * @param account Profile containing the selected image.
     * @param path Selected image path.
     * @param onSuccess Called after Storage deletion and reference cleanup succeed.
     * @param onError Called if the selection is stale or removal fails.
     */
    open fun removeProfileImage(
        account: Account,
        path: String,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit,
    ) {
        if (path.isBlank()) {
            onError(IllegalArgumentException("No profile image exists."))
            return
        }
        val reference = accounts.document(account.id)
        if (account.compressedImage.isNotBlank() &&
            account.compressedImage == path
        ) {
            firestore.runTransaction { transaction ->
                val document = transaction.get(reference)

                check(document.exists()) {
                    "Profile no longer exists."
                }

                check(document.getString("compressedImage") == path) {
                    "The selected profile image has changed. Refresh the list."
                }

                transaction.update(
                    reference,
                    "compressedImage",
                    ""
                )

                true
            }
                .addOnSuccessListener {
                    onSuccess()
                }
                .addOnFailureListener(onError)

            return
        }
        reference
            .get(Source.SERVER)
            .addOnSuccessListener { document ->
                if (!document.exists() || document.getString("imagePath") != path) {
                    onError(
                        IllegalStateException(
                            "The selected profile image has changed. Refresh the list."
                        )
                    )
                    return@addOnSuccessListener
                }
                FirebaseConnector("accounts", firestore)
                    .removeImage(
                        path,
                        storage ?: Firebase.storage,
                        onSuccess = {
                            firestore
                                .runTransaction { transaction ->
                                    val current = transaction.get(reference)
                                    check(current.exists()) { "Profile no longer exists." }
                                    if (current.getString("imagePath") == path) {
                                        transaction.update(reference, "imagePath", "")
                                    }
                                    true
                                }
                                .addOnSuccessListener { onSuccess() }
                                .addOnFailureListener(onError)
                        },
                        onError = onError,
                    )
            }
            .addOnFailureListener(onError)
    }
}
