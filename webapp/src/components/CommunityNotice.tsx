import { useI18n } from "../i18n";
import { useCountry } from "../state";
import { countryOf } from "../content/countries";

// The note above a community-content list (Red de ayuda, Búsqueda, A salvo): the content is
// community-made — in EVERY country, Colombia included — plus, for a trial country (`beta`), that there
// are no local moderators yet. In the page flow (not the sticky header), so it scrolls away.
type UnverifiedKey = "board_unverified" | "search_unverified" | "safe_unverified";

// `lead` (optional) is a section intro shown first in the SAME box, so a tab never stacks two callouts.
export function CommunityNotice({ unverified, lead }: { unverified: UnverifiedKey; lead?: "safe_lead" }) {
  const { t } = useI18n();
  const { country } = useCountry();
  const trial = countryOf(country).beta;
  return (
    <div className="mb-3 rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-neutral-700">
      {/* The intro reads as the section's purpose (brand teal), the cautions as cautions below it. */}
      {lead && <p className="mb-1 font-medium text-primary">{t(lead)}</p>}
      <p>{t(unverified)}</p>
      {trial && <p className="mt-1">{t("community_beta_notice")}</p>}
    </div>
  );
}
