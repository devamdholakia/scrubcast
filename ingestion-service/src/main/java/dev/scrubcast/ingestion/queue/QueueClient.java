package dev.scrubcast.ingestion.queue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

// Thin wrapper over SQS that works with queue names instead of URLs
@Component
public class QueueClient {

    private final SqsClient sqs;
    private final Map<String, String> urls = new ConcurrentHashMap<>();

    public QueueClient(SqsClient sqs) {
        this.sqs = sqs;
    }

    public void send(String queue, String body) {
        sqs.sendMessage(r -> r.queueUrl(url(queue)).messageBody(body));
    }

    public List<Message> receive(String queue, int max, int waitSeconds) {
        return sqs.receiveMessage(r -> r.queueUrl(url(queue))
                .maxNumberOfMessages(max)
                .waitTimeSeconds(waitSeconds)).messages();
    }

    public void delete(String queue, Message message) {
        sqs.deleteMessage(r -> r.queueUrl(url(queue)).receiptHandle(message.receiptHandle()));
    }

    public long depth(String queue) {
        var attrs = sqs.getQueueAttributes(r -> r.queueUrl(url(queue))
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)).attributes();
        return Long.parseLong(attrs.getOrDefault(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "0"));
    }

    private String url(String queue) {
        return urls.computeIfAbsent(queue, name -> sqs.getQueueUrl(r -> r.queueName(name)).queueUrl());
    }
}
