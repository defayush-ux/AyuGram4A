/*
 * SlutyGram: independent implementation of the chat-history hook that AyuGram4A keeps in a private
 * repository (AyuGram4A_proprietary). Written from the call sites in the public AyuGram4A code,
 * NOT derived from AyuGram's closed source. GPL v2 like the rest of the project.
 */
package com.slutygram.history;

import android.util.Pair;
import android.util.SparseArray;

import com.radolyn.ayugram.database.entities.DeletedMessage;
import com.radolyn.ayugram.database.entities.DeletedMessageFull;
import com.radolyn.ayugram.database.entities.DeletedMessageReaction;
import com.radolyn.ayugram.messages.AyuMessagesController;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

public class AyuHistoryHook {

    /** first = smallest message id in the list, second = biggest (0/0 for an empty list). */
    public static Pair<Integer, Integer> getMinAndMaxIds(List<MessageObject> messages) {
        if (messages == null || messages.isEmpty()) {
            return new Pair<>(0, 0);
        }
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (MessageObject message : messages) {
            int id = message.getId();
            min = Math.min(min, id);
            max = Math.max(max, id);
        }
        return new Pair<>(min, max);
    }

    /**
     * Adds locally saved deleted messages (ids in [startId, endId]) to a freshly loaded batch of
     * messages. messArr is newest-first for normal chats and oldest-first for secret chats.
     */
    public static void doHook(int account,
                              ArrayList<MessageObject> messArr,
                              SparseArray<MessageObject>[] messagesDict,
                              int startId,
                              int endId,
                              long dialogId,
                              int limit,
                              long topicId,
                              boolean isSecretChat) {
        if (messArr == null || dialogId == 0) {
            return;
        }

        try {
            long userId = UserConfig.getInstance(account).getClientUserId();
            List<DeletedMessageFull> saved = AyuMessagesController.getInstance()
                    .getMessages(userId, dialogId, topicId, startId, endId, limit);
            if (saved == null || saved.isEmpty()) {
                return;
            }

            HashSet<Integer> known = new HashSet<>();
            for (MessageObject message : messArr) {
                known.add(message.getId());
            }

            boolean added = false;
            for (DeletedMessageFull full : saved) {
                DeletedMessage deleted = full.message;
                if (deleted == null || known.contains(deleted.messageId)) {
                    continue;
                }
                // the real message is already shown in this chat
                if (messagesDict != null && messagesDict.length > 0 && messagesDict[0] != null
                        && messagesDict[0].indexOfKey(deleted.messageId) >= 0) {
                    continue;
                }

                TLRPC.TL_message msg = new TLRPC.TL_message();
                AyuMessageUtils.map(deleted, msg, account);
                AyuMessageUtils.mapMedia(deleted, msg);
                msg.dialog_id = dialogId;
                msg.ayuDeleted = true;
                msg.reactions = buildReactions(full.reactions);

                // NB: do not put it into messagesDict - ChatActivity does that itself and would
                // treat the message as a duplicate and drop it
                messArr.add(new MessageObject(account, msg, true, true));
                known.add(deleted.messageId);
                added = true;
            }

            if (added) {
                Collections.sort(messArr, (a, b) -> isSecretChat
                        ? Integer.compare(a.getId(), b.getId())
                        : Integer.compare(b.getId(), a.getId()));
            }
        } catch (Throwable t) {
            // never break chat loading because of the history feature
            FileLog.e(t);
        }
    }

    private static TLRPC.TL_messageReactions buildReactions(List<DeletedMessageReaction> saved) {
        if (saved == null || saved.isEmpty()) {
            return null;
        }
        TLRPC.TL_messageReactions reactions = new TLRPC.TL_messageReactions();
        for (DeletedMessageReaction item : saved) {
            TLRPC.TL_reactionCount count = new TLRPC.TL_reactionCount();
            count.count = item.count;
            count.chosen = item.selfSelected;
            if (item.isCustom) {
                TLRPC.TL_reactionCustomEmoji custom = new TLRPC.TL_reactionCustomEmoji();
                custom.document_id = item.documentId;
                count.reaction = custom;
            } else {
                TLRPC.TL_reactionEmoji emoji = new TLRPC.TL_reactionEmoji();
                emoji.emoticon = item.emoticon;
                count.reaction = emoji;
            }
            reactions.results.add(count);
        }
        return reactions;
    }
}
