import { describe, expect, it } from "vitest";
import { COUNTRIES, countryOf, DEFAULT_COUNTRY } from "./countries";

describe("countries", () => {
  it("keeps Colombia as the only country out of trial (mirrors core/domain Country.beta)", () => {
    expect(COUNTRIES.filter((c) => !c.beta).map((c) => c.code)).toEqual(["CO"]);
  });

  it("falls back to the default (non-trial) country for an unknown or missing code", () => {
    expect(countryOf("ZZ").code).toBe(DEFAULT_COUNTRY);
    expect(countryOf(undefined).beta).toBe(false);
    expect(countryOf("PE").beta).toBe(true);
  });
});
