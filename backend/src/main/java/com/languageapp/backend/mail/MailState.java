package com.languageapp.backend.mail;

/** ACCEPTED means SMTP accepted the message, never proof of arrival in an inbox. */
public enum MailState { PENDING, SENDING, RETRY, ACCEPTED, EXPIRED, CANCELLED, FAILED }
