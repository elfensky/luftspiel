file(READ "${TARGET}" _c)
if(NOT _c MATCHES "ffile-prefix-map")
    string(REPLACE
        "my $cflags = join(' ', @ARGV);"
        "my $cflags = join(' ', @ARGV);\n$cflags =~ s/-ffile-prefix-map=\\S+\\s*//g;"
        _c "${_c}")
    file(WRITE "${TARGET}" "${_c}")
endif()
# OpenSSL writes its build date into libcrypto.so: a fixed date makes every build the same
string(REPLACE "\$ENV{'SOURCE_DATE_EPOCH'} // time()" "1773107171" _c "${_c}")
if(NOT _c MATCHES "gmtime\\(1773107171\\)")
    message(FATAL_ERROR "mkbuildinf.pl has no known build date")
endif()
file(WRITE "${TARGET}" "${_c}")
