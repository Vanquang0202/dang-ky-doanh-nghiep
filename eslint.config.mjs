import parser from "@typescript-eslint/parser";
import next from "@next/eslint-plugin-next";

export default [
  { ignores: ["**/.next/**", "**/target/**", "**/next-env.d.ts", ".local/**"] },
  {
    files: ["**/*.{ts,tsx,mjs}"],
    languageOptions: { parser },
    plugins: { "@next/next": next },
    rules: {
      ...next.configs.recommended.rules,
      ...next.configs["core-web-vitals"].rules,
      "@next/next/no-html-link-for-pages": "off",
      "no-debugger": "error",
      "no-unused-vars": ["error", { args: "none" }],
      "no-unreachable": "error",
      "no-constant-condition": "error"
    }
  }
];
