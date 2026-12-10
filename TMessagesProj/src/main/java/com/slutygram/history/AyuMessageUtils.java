/*
 * SlutyGram: independent implementation of the helper that AyuGram4A keeps in a private
 * repository (AyuGram4A_proprietary). Written from the call sites in the public AyuGram4A code,
 * NOT derived from AyuGram's closed source. GPL v2 like the rest of the project.
 */
package com.slutygram.history;

import android.graphics.BitmapFactory;
import android.text.TextUtils;

import com.radolyn.ayugram.AyuConstants;
import com.radolyn.ayugram.database.entities.AyuMessageBase;
import com.radolyn.ayugram.messages.AyuMessagesController;
import com.radolyn.ayugram.messages.AyuSavePreferences;
import com.radolyn.ayugram.utils.AyuFileLocation;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class AyuMessageUtils {

    // ---------------------------------------------------------------- message -> entity

    /** Copies the (old) message from prefs into a history entity (deleted message or edit revision). */
    public static void map(AyuSavePreferences prefs, AyuMessageBase base) {
        TLRPC.Message msg = prefs.getMessage();

        base.userId = prefs.getUserId();
        base.dialogId = prefs.getDialogId();
        base.topicId = prefs.getTopicId();
        base.messageId = prefs.getMessageId();
        base.entityCreateDate = prefs.getRequestCatchTime() > 0
                ? prefs.getRequestCatchTime()
                : (int) (System.currentTimeMillis() / 1000);

        if (msg == null) {
            return;
        }

        base.groupedId = msg.grouped_id;
        base.peerId = msg.peer_id != null ? MessageObject.getPeerId(msg.peer_id) : prefs.getDialogId();
        base.fromId = MessageObject.getFromChatId(msg);
        base.date = msg.date;
        base.flags = msg.flags;
        base.editDate = msg.edit_date;
        base.views = msg.views;

        if (msg.fwd_from != null) {
            base.fwdFlags = msg.fwd_from.flags;
            base.fwdFromId = msg.fwd_from.from_id != null ? MessageObject.getPeerId(msg.fwd_from.from_id) : 0;
            base.fwdName = msg.fwd_from.from_name;
            base.fwdDate = msg.fwd_from.date;
            base.fwdPostAuthor = msg.fwd_from.post_author;
        }

        if (msg.reply_to != null) {
            base.replyFlags = msg.reply_to.flags;
            base.replyMessageId = msg.reply_to.reply_to_msg_id;
            base.replyPeerId = msg.reply_to.reply_to_peer_id != null ? MessageObject.getPeerId(msg.reply_to.reply_to_peer_id) : 0;
            base.replyTopId = msg.reply_to.reply_to_top_id;
            base.replyForumTopic = msg.reply_to.forum_topic;
        }

        base.text = msg.message;
        base.textEntities = serializeEntities(msg.entities);
    }

    /**
     * Records the media of the message. If saveFile is true the downloaded file is copied into the
     * "Saved Attachments" folder (so it survives cache cleaning), otherwise the current path is kept.
     */
    public static void mapMedia(AyuSavePreferences prefs, AyuMessageBase base, boolean saveFile) {
        base.documentType = AyuConstants.DOCUMENT_TYPE_NONE;

        TLRPC.Message msg = prefs.getMessage();
        if (msg == null || msg.media == null) {
            return;
        }

        int account = prefs.getAccountId();
        TLRPC.MessageMedia media = msg.media;

        try {
            if (media instanceof TLRPC.TL_messageMediaPhoto && media.photo != null) {
                base.documentType = AyuConstants.DOCUMENT_TYPE_PHOTO;
                base.mimeType = "image/jpeg";
                base.mediaPath = keepFile(FileLoader.getInstance(account).getPathToMessage(msg), saveFile, base);
            } else if (media instanceof TLRPC.TL_messageMediaDocument && media.document != null) {
                TLRPC.Document doc = media.document;
                base.mimeType = doc.mime_type;

                if (MessageObject.isStickerDocument(doc)) {
                    base.documentType = AyuConstants.DOCUMENT_TYPE_STICKER;
                    base.documentSerialized = serializeDocument(doc);
                } else {
                    base.documentType = AyuConstants.DOCUMENT_TYPE_FILE;
                    base.documentAttributesSerialized = serializeAttributes(doc.attributes);
                    base.hqThumbPath = keepFile(findThumb(account, doc), saveFile, base);
                }
                base.mediaPath = keepFile(FileLoader.getInstance(account).getPathToMessage(msg), saveFile, base);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    // ---------------------------------------------------------------- entity -> message

    /** Rebuilds the text part of a TLRPC message from a history entity. */
    public static void map(AyuMessageBase base, TLRPC.Message msg, int account) {
        msg.id = base.messageId;
        msg.dialog_id = base.dialogId;
        msg.date = base.date;
        msg.flags = base.flags;
        msg.edit_date = base.editDate;
        msg.views = base.views;
        msg.grouped_id = base.groupedId;

        msg.peer_id = makePeer(account, base.peerId != 0 ? base.peerId : base.dialogId);
        if (base.fromId != 0) {
            msg.from_id = makePeer(account, base.fromId);
        }
        msg.out = base.fromId != 0 && base.fromId == UserConfig.getInstance(account).getClientUserId();

        msg.message = base.text == null ? "" : base.text;
        msg.entities = deserializeEntities(base.textEntities);

        if (base.fwdFlags != 0 || base.fwdFromId != 0 || base.fwdName != null || base.fwdDate != 0) {
            TLRPC.TL_messageFwdHeader fwd = new TLRPC.TL_messageFwdHeader();
            fwd.flags = base.fwdFlags;
            if (base.fwdFromId != 0) {
                fwd.from_id = makePeer(account, base.fwdFromId);
            }
            fwd.from_name = base.fwdName;
            fwd.date = base.fwdDate;
            fwd.post_author = base.fwdPostAuthor;
            msg.fwd_from = fwd;
        }

        if (base.replyMessageId != 0) {
            TLRPC.TL_messageReplyHeader reply = new TLRPC.TL_messageReplyHeader();
            reply.flags = base.replyFlags;
            reply.reply_to_msg_id = base.replyMessageId;
            if (base.replyPeerId != 0) {
                reply.reply_to_peer_id = makePeer(account, base.replyPeerId);
            }
            reply.reply_to_top_id = base.replyTopId;
            reply.forum_topic = base.replyForumTopic;
            msg.reply_to = reply;
        }
    }

    /** Rebuilds msg.media from the saved files. Falls back to "no media" if nothing usable is saved. */
    public static void mapMedia(AyuMessageBase base, TLRPC.Message msg) {
        msg.media = new TLRPC.TL_messageMediaEmpty();

        try {
            File file = TextUtils.isEmpty(base.mediaPath) ? null : new File(base.mediaPath);
            boolean hasFile = file != null && file.exists();

            if (base.documentType == AyuConstants.DOCUMENT_TYPE_PHOTO && hasFile) {
                TLRPC.TL_photo photo = new TLRPC.TL_photo();
                photo.id = Utilities.random.nextLong();
                photo.date = base.date;
                photo.file_reference = new byte[0];
                photo.sizes.add(localSize("x", file));

                TLRPC.TL_messageMediaPhoto media = new TLRPC.TL_messageMediaPhoto();
                media.flags = 1;
                media.photo = photo;
                msg.media = media;
            } else if (base.documentType == AyuConstants.DOCUMENT_TYPE_STICKER && base.documentSerialized != null) {
                TLRPC.Document doc = deserializeDocument(base.documentSerialized);
                if (doc != null) {
                    TLRPC.TL_messageMediaDocument media = new TLRPC.TL_messageMediaDocument();
                    media.flags = 1;
                    media.document = doc;
                    msg.media = media;
                }
            } else if (base.documentType == AyuConstants.DOCUMENT_TYPE_FILE && hasFile) {
                TLRPC.TL_document doc = new TLRPC.TL_document();
                doc.id = Utilities.random.nextLong();
                doc.date = base.date;
                doc.file_reference = new byte[0];
                doc.mime_type = TextUtils.isEmpty(base.mimeType) ? "application/octet-stream" : base.mimeType;
                doc.size = file.length();
                doc.localPath = file.getAbsolutePath();
                doc.attributes = deserializeAttributes(base.documentAttributesSerialized);

                boolean hasName = false;
                for (TLRPC.DocumentAttribute attr : doc.attributes) {
                    if (attr instanceof TLRPC.TL_documentAttributeFilename) {
                        hasName = true;
                        break;
                    }
                }
                if (!hasName) {
                    TLRPC.TL_documentAttributeFilename name = new TLRPC.TL_documentAttributeFilename();
                    name.file_name = file.getName();
                    doc.attributes.add(name);
                }

                if (!TextUtils.isEmpty(base.hqThumbPath) && new File(base.hqThumbPath).exists()) {
                    doc.thumbs.add(localSize("m", new File(base.hqThumbPath)));
                }

                TLRPC.TL_messageMediaDocument media = new TLRPC.TL_messageMediaDocument();
                media.flags = 1;
                media.document = doc;
                msg.media = media;
                msg.attachPath = file.getAbsolutePath();
            }
        } catch (Throwable t) {
            FileLog.e(t);
            msg.media = new TLRPC.TL_messageMediaEmpty();
        }
    }

    // ---------------------------------------------------------------- helpers

    private static TLRPC.PhotoSize localSize(String type, File file) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), opts);

        TLRPC.TL_photoSize size = new TLRPC.TL_photoSize();
        size.type = type;
        size.w = opts.outWidth > 0 ? opts.outWidth : 512;
        size.h = opts.outHeight > 0 ? opts.outHeight : 512;
        size.size = (int) file.length();
        size.location = new AyuFileLocation(file.getAbsolutePath());
        return size;
    }

    private static File findThumb(int account, TLRPC.Document doc) {
        if (doc == null || doc.thumbs == null) {
            return null;
        }
        for (int i = doc.thumbs.size() - 1; i >= 0; i--) {
            TLRPC.PhotoSize size = doc.thumbs.get(i);
            if (size == null || size instanceof TLRPC.TL_photoStrippedSize || size instanceof TLRPC.TL_photoSizeEmpty) {
                continue;
            }
            File f = FileLoader.getInstance(account).getPathToAttach(size);
            if (f != null && f.exists() && f.length() > 0) {
                return f;
            }
        }
        return null;
    }

    /** Returns the path to remember for src; copies it into the attachments folder when copy is true. */
    private static String keepFile(File src, boolean copy, AyuMessageBase base) {
        if (src == null || !src.exists() || src.length() == 0) {
            return null;
        }
        if (!copy) {
            return src.getAbsolutePath();
        }
        try {
            File dir = AyuMessagesController.attachmentsPath;
            if (!dir.exists()) {
                dir.mkdirs();
            }
            File dst = new File(dir, base.dialogId + "_" + base.messageId + "_" + base.entityCreateDate + "_" + src.getName());
            if (!dst.exists()) {
                AndroidUtilities.copyFile(src, dst);
            }
            return dst.getAbsolutePath();
        } catch (IOException | RuntimeException e) {
            FileLog.e(e);
            return src.getAbsolutePath();
        }
    }

    private static TLRPC.Peer makePeer(int account, long id) {
        if (id > 0) {
            TLRPC.TL_peerUser peer = new TLRPC.TL_peerUser();
            peer.user_id = id;
            return peer;
        }
        long chatId = -id;
        TLRPC.Chat chat = MessagesController.getInstance(account).getChat(chatId);
        if (ChatObject.isChannel(chat)) {
            TLRPC.TL_peerChannel peer = new TLRPC.TL_peerChannel();
            peer.channel_id = chatId;
            return peer;
        }
        TLRPC.TL_peerChat peer = new TLRPC.TL_peerChat();
        peer.chat_id = chatId;
        return peer;
    }

    private static byte[] serializeEntities(List<TLRPC.MessageEntity> entities) {
        if (entities == null || entities.isEmpty()) {
            return null;
        }
        try {
            SerializedData data = new SerializedData();
            data.writeInt32(entities.size());
            for (TLRPC.MessageEntity entity : entities) {
                entity.serializeToStream(data);
            }
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static ArrayList<TLRPC.MessageEntity> deserializeEntities(byte[] bytes) {
        ArrayList<TLRPC.MessageEntity> result = new ArrayList<>();
        if (bytes == null || bytes.length == 0) {
            return result;
        }
        try {
            SerializedData data = new SerializedData(bytes);
            int count = data.readInt32(false);
            for (int i = 0; i < count; i++) {
                TLRPC.MessageEntity entity = TLRPC.MessageEntity.TLdeserialize(data, data.readInt32(false), false);
                if (entity == null) {
                    break;
                }
                result.add(entity);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return result;
    }

    private static byte[] serializeAttributes(List<TLRPC.DocumentAttribute> attributes) {
        if (attributes == null || attributes.isEmpty()) {
            return null;
        }
        try {
            SerializedData data = new SerializedData();
            data.writeInt32(attributes.size());
            for (TLRPC.DocumentAttribute attr : attributes) {
                attr.serializeToStream(data);
            }
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static ArrayList<TLRPC.DocumentAttribute> deserializeAttributes(byte[] bytes) {
        ArrayList<TLRPC.DocumentAttribute> result = new ArrayList<>();
        if (bytes == null || bytes.length == 0) {
            return result;
        }
        try {
            SerializedData data = new SerializedData(bytes);
            int count = data.readInt32(false);
            for (int i = 0; i < count; i++) {
                TLRPC.DocumentAttribute attr = TLRPC.DocumentAttribute.TLdeserialize(data, data.readInt32(false), false);
                if (attr == null) {
                    break;
                }
                result.add(attr);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return result;
    }

    private static byte[] serializeDocument(TLRPC.Document doc) {
        try {
            SerializedData data = new SerializedData();
            doc.serializeToStream(data);
            return data.toByteArray();
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }

    private static TLRPC.Document deserializeDocument(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            SerializedData data = new SerializedData(bytes);
            return TLRPC.Document.TLdeserialize(data, data.readInt32(false), false);
        } catch (Throwable t) {
            FileLog.e(t);
            return null;
        }
    }
}
