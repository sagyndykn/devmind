import tseslint from "typescript-eslint";
import hooks from "eslint-plugin-react-hooks";
export default tseslint.config(...tseslint.configs.recommended, {
  files: ["src/**/*.{tsx,ts}"],
  plugins: { "react-hooks": hooks },
  rules: hooks.configs.recommended.rules,
});
