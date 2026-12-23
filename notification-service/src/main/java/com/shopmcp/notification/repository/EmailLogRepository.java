package com.shopmcp.notification.repository;

import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.shopmcp.notification.entity.EmailLog;
import com.shopmcp.notification.repository.support.FirestoreReactive;
import com.shopmcp.notification.repository.support.FirestoreValues;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Repository;
import reactor.core.publisher.Mono;

@Repository
public class EmailLogRepository {

    public static final String COLLECTION = "email_logs";
    static final String ID = "id";
    static final String USER_ID = "userId";
    static final String TO_EMAIL_MASKED = "toEmailMasked";
    static final String SUBJECT = "subject";
    static final String BODY_PREVIEW = "bodyPreview";
    static final String STATUS = "status";
    static final String ERROR = "error";
    static final String CREATED_AT = "createdAt";
    static final String UPDATED_AT = "updatedAt";

    private final Firestore firestore;

    public EmailLogRepository(Firestore firestore) {
        this.firestore = firestore;
    }

    public Mono<EmailLog> save(EmailLog emailLog) {
        return FirestoreReactive.mono(() -> collection().document(emailLog.id()).create(toDocument(emailLog)))
                .thenReturn(emailLog);
    }

    public Mono<Integer> deleteCreatedBefore(Instant cutoff, int limit) {
        Query expired = collection()
                .whereLessThan(CREATED_AT, FirestoreValues.timestamp(cutoff))
                .limit(limit);
        return FirestoreReactive.documents(expired)
                .map(DocumentSnapshot::getReference)
                .collectList()
                .flatMap(references -> FirestoreBatches.write(firestore, references,
                        (batch, reference) -> batch.delete(reference)));
    }

    private CollectionReference collection() {
        return firestore.collection(COLLECTION);
    }

    private Map<String, Object> toDocument(EmailLog emailLog) {
        Map<String, Object> document = new HashMap<>();
        document.put(ID, emailLog.id());
        document.put(USER_ID, emailLog.userId());
        document.put(TO_EMAIL_MASKED, emailLog.toEmailMasked());
        document.put(SUBJECT, emailLog.subject());
        document.put(BODY_PREVIEW, emailLog.bodyPreview());
        document.put(STATUS, emailLog.status().name());
        document.put(ERROR, emailLog.error());
        document.put(CREATED_AT, FirestoreValues.timestamp(emailLog.createdAt()));
        document.put(UPDATED_AT, FirestoreValues.timestamp(emailLog.createdAt()));
        return document;
    }
}
