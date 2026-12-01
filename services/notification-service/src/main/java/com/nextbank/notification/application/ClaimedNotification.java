package com.nextbank.notification.application;

import com.nextbank.notification.domain.Notification;
import java.util.UUID;

/** A notification leased to one dispatcher. Only the holder of {@code token} may record the delivery result. */
public record ClaimedNotification(Notification notification, UUID token, int attempts) {}
