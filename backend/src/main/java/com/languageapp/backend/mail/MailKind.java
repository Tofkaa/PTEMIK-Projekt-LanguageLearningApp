package com.languageapp.backend.mail;

public enum MailKind {
    VERIFICATION, PASSWORD_RESET, ACCOUNT_DELETION, EMAIL_CHANGE_OTP, EMAIL_CHANGE_NOTICE, OAUTH_LINK_OTP, OAUTH_LINK_NOTICE, TOTP_NOTICE;
    public boolean notice(){return this==EMAIL_CHANGE_NOTICE || this==OAUTH_LINK_NOTICE || this==TOTP_NOTICE;}
}
