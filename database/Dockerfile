# Same PostgreSQL major and Alpine UID as the existing named volume.
FROM postgres:15.19-alpine@sha256:54e0dd8e8cddcdbb9156c2486eed5a43eccb7214d7c6828097d41ce049fb3984

# The upstream entrypoint uses gosu only when started as root. Run directly as
# postgres instead, removing the unused Go executable and its vulnerable runtime.
RUN apk upgrade --no-cache && apk add --no-cache 'busybox>=1.37.0-r35' 'krb5-libs>=1.22.5-r0' \
    && rm /usr/local/bin/gosu \
    && mkdir -p /usr/local/share/languageapp && chmod 0755 /usr/local/share/languageapp
COPY --chmod=0555 bootstrap-app-role.sh /usr/local/bin/bootstrap-app-role
COPY --chmod=0444 bootstrap-app-role.sql /usr/local/share/languageapp/bootstrap-app-role.sql
USER postgres
