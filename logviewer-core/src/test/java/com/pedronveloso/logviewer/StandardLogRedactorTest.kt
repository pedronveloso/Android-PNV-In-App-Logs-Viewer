package com.pedronveloso.logviewer

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StandardLogRedactorTest {
  @Test
  fun `redacts urls credentials and user identifiers`() {
    val input =
      "https://example.com/private?code=topsecret " +
        "Authorization: Bearer abc.123 " +
        "access_token=secret123 " +
        "password=\"hunter2\" " +
        "user=person@example.com " +
        "id=123e4567-e89b-42d3-a456-426614174000"

    val result = StandardLogRedactor.redact(input)

    assertThat(result).contains("https://example.com/<redacted>")
    assertThat(result).contains("Authorization: <redacted>")
    assertThat(result).contains("access_token=<redacted>")
    assertThat(result).contains("password=<redacted>")
    assertThat(result).doesNotContain("topsecret")
    assertThat(result).doesNotContain("secret123")
    assertThat(result).doesNotContain("abc.123")
    assertThat(result).doesNotContain("hunter2")
    assertThat(result).doesNotContain("person@example.com")
    assertThat(result).doesNotContain("123e4567-e89b-42d3-a456-426614174000")
  }

  @Test
  fun `redacts standalone credentials and multiple urls`() {
    val result =
      StandardLogRedactor.redact(
        "Basic dXNlcjpwYXNz from https://old.example/path to https://new.example/?token=abc",
      )

    assertThat(result)
      .isEqualTo(
        "Basic <redacted> from https://old.example/<redacted> to https://new.example/<redacted>",
      )
  }

  @Test
  fun `keeps ordinary diagnostics readable`() {
    assertThat(StandardLogRedactor.redact("Pipeline completed in 42 ms"))
      .isEqualTo("Pipeline completed in 42 ms")
  }

  @Test
  fun `a second pass changes nothing`() {
    val once =
      StandardLogRedactor.redact(
        "GET https://example.com:8080/a?b=c password=x Authorization: Bearer abc me@example.com",
      )

    assertThat(StandardLogRedactor.redact(once)).isEqualTo(once)
  }

  @Test
  fun `a marker after a url does not leave its path in place`() {
    assertThat(StandardLogRedactor.redact("https://example.com/private<redacted>"))
      .doesNotContain("private")
  }

  @Test
  fun `redacts json fields bare tokens and cookies`() {
    val result =
      StandardLogRedactor.redact(
        "{\"password\":\"hunter2\",\"access_token\":\"abc123\"} token=t0k auth_token: a7h\n" +
          "Authorization: Token k3y\nCookie: sid=c00k; other=m0re\nnext line",
      )

    listOf("hunter2", "abc123", "t0k", "a7h", "k3y", "c00k", "m0re").forEach {
      assertThat(result).doesNotContain(it)
    }
    assertThat(result).contains("next line")
    assertThat(StandardLogRedactor.redact(result)).isEqualTo(result)
  }
}
