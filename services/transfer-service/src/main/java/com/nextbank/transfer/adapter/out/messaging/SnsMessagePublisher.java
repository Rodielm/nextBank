package com.nextbank.transfer.adapter.out.messaging;

import com.nextbank.transfer.application.outbox.MessagePublisher;
import com.nextbank.transfer.application.outbox.OutboxMessage;
import com.nextbank.transfer.application.outbox.PublishFailedException;
import java.util.Map;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;

/** Publishes the stored envelope, unchanged, to the transfer-events topic. */
class SnsMessagePublisher implements MessagePublisher {

    private final SnsClient sns;
    private final String topicArn;

    SnsMessagePublisher(SnsClient sns, String topicArn) {
        this.sns = sns;
        this.topicArn = topicArn;
    }

    @Override
    public void publish(OutboxMessage message) {
        try {
            sns.publish(b -> b.topicArn(topicArn).message(message.payload()).messageAttributes(Map.of(
                    "eventType", string(message.eventType()),
                    "eventId", string(message.id().toString()))));
        } catch (SdkException e) {
            throw new PublishFailedException("SNS publish failed: " + e.getMessage(), e);
        }
    }

    private static MessageAttributeValue string(String value) {
        return MessageAttributeValue.builder().dataType("String").stringValue(value).build();
    }
}
