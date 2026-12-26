import type { Page, TestInfo } from '@playwright/test';

import { ADMIN, asSampleOwner } from './admin';
import { bigEnoughToPress, expect, fitsTheScreen, heading, open, test, usableByEverybody } from './test';

/** Usable with a screen reader and by touch, and nothing sticks out of a small screen. */
async function fine(page: Page): Promise<void> {
  // On a big screen the menu stays at the top while the page moves under it. A button that has slid under
  // the menu's links would be measured as too small to press, so every check starts at the top of the page.
  await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
  await usableByEverybody(page);
  await bigEnoughToPress(page);
  await fitsTheScreen(page);
}

/** The bar at the bottom that says what just happened. */
const bar = (page: Page) => page.locator('ui-message-bar');

/** The screen size in letters: names and words with it stay apart, as both sizes run at the same time. */
const screen = (info: TestInfo) => (info.project.use.isMobile ? 'phone' : 'laptop');

/** Different in every run and on every screen size, so that runs side by side do not meet. */
const uniqueOf = (info: TestInfo) => `${Date.now().toString(36)}-${screen(info)}`;

/** A square photo, made by the browser, large enough for the shop: at least 600 pixels on each side. */
async function photo(page: Page): Promise<Buffer> {
  const bytes = await page.evaluate(async () => {
    const canvas = document.createElement('canvas');
    canvas.width = 640;
    canvas.height = 640;
    const g = canvas.getContext('2d') as CanvasRenderingContext2D;
    g.fillStyle = '#1f4e79';
    g.fillRect(0, 0, 640, 640);
    g.fillStyle = '#f2c14e';
    g.beginPath();
    g.arc(320, 320, 200, 0, Math.PI * 2);
    g.fill();
    const blob = await new Promise<Blob>((done) => canvas.toBlob((b) => done(b as Blob), 'image/png'));
    return [...new Uint8Array(await blob.arrayBuffer())];
  });
  return Buffer.from(bytes);
}

test('departments are added, renamed, moved and removed', async ({ page }, info) => {
  const name = `Test department ${uniqueOf(info)}`;
  const renamed = `${name} again`;
  await asSampleOwner(page);
  await open(page, `${ADMIN}/departments`);
  await expect(heading(page)).toHaveText('Departments');
  const list = page.getByRole('list', { name: 'The departments, in their order' });

  await page.getByLabel('A new department').fill(name);
  await page.getByRole('button', { name: 'Add the department' }).click();
  await expect(list.getByText(name, { exact: true })).toBeVisible();
  await expect(bar(page)).toContainText(`Added the department “${name}”`);
  await fine(page);

  await page.getByRole('button', { name: `Rename ${name}` }).click();
  await page.getByLabel('New name').fill(renamed);
  await page.getByRole('button', { name: 'Save the name' }).click();
  await expect(list.getByText(renamed, { exact: true })).toBeVisible();

  await page.getByRole('button', { name: `Move ${renamed} up` }).click();
  await expect(bar(page)).toContainText(`Moved “${renamed}” up.`);

  await page.getByRole('button', { name: `Remove ${renamed}` }).click();
  await expect(page.getByText(`Remove ${renamed} from the shop?`)).toBeVisible();
  await fine(page);
  await page.getByRole('button', { name: 'Yes, remove it' }).click();
  await expect(bar(page)).toContainText(`Removed the department “${renamed}”.`);
  await expect(list.getByText(renamed, { exact: true })).toHaveCount(0);
});

test.describe('a product', () => {
  // a name left out on purpose is answered with 422
  test.use({ expected: /\b422\b/ });

  test('is added, gets a size, a price, a stock and a photo, goes on sale and off again', async ({ page, isMobile }, info) => {
    // the server prepares a video with ffmpeg, which can take a minute
    test.setTimeout(240_000);
    const unique = uniqueOf(info);
    const name = `Test umbrella ${unique}`;
    const sku = `TEST-${unique}`.toUpperCase();
    const line = `${name}, Navy`;

    await asSampleOwner(page);
    await open(page, `${ADMIN}/products`);
    await expect(heading(page)).toHaveText('Products');
    await page.getByRole('link', { name: 'Add a product' }).click();
    await expect(heading(page)).toHaveText('New product');
    await expect(page).toHaveTitle('New product · Admin');

    // the server points out what is missing, at its field
    await page.getByRole('button', { name: 'Add the product' }).click();
    await expect(page.getByText('Please give the product a name.')).toBeVisible();
    await fine(page);

    await page.getByLabel('Name', { exact: true }).fill(name);
    await page.getByLabel('Description').fill('Opens with one push and fits in a bag. Strong in the monsoon wind.');
    await page.getByLabel('Short facts, one on each line').fill('Opens with one push\nWeighs 300 g');
    await page.getByLabel('What it is for').fill('rain, travel');
    await page.getByLabel('Country of origin').fill('India');
    await page.getByLabel('Common name').fill('Umbrella');
    await page.getByLabel('Net quantity').fill('1 piece');
    await page.getByLabel('Their name').fill('Test Umbrella Works');
    await page.getByLabel('Their address').fill('12 Test Road, Pune 411001');
    await page.getByLabel('Customer care: name').fill('Test care desk');
    await page.getByLabel('Customer care: address').fill('12 Test Road, Pune 411001');
    await page.getByLabel('Customer care: phone').fill('+91 20 1234 5678');
    await page.getByLabel('Customer care: email').fill('care@example.com');
    await page.getByRole('button', { name: 'Add the product' }).click();

    await expect(heading(page)).toHaveText(name);
    await expect(page).toHaveURL(/\/products\/\d+$/);
    await expect(page).toHaveTitle(`${name} · Admin`);
    await expect(bar(page)).toContainText('The product is added.');
    await expect(page.getByRole('heading', { level: 2, name: 'Draft' })).toBeVisible();
    await expect(page.getByText('Before it can be on sale, it needs at least one size or colour and a photo.')).toBeVisible();
    await fine(page);

    // the links at the top move to the parts without leaving the page
    await page.getByRole('navigation', { name: 'Parts of the product' }).getByRole('link', { name: 'Photos' }).click();
    await expect(page.getByRole('heading', { level: 2, name: 'Photos' })).toBeFocused();

    // a size and colour
    await page.getByRole('button', { name: 'Add a size or colour' }).click();
    const sizes = page.getByRole('list', { name: 'Sizes and colours' });
    const first = sizes.getByRole('listitem').first();
    await expect(first.getByLabel('Colour', { exact: true })).toBeFocused();
    await first.getByLabel('Colour', { exact: true }).fill('Navy');
    await first.getByLabel('SKU').fill(sku);
    await first.getByLabel('MRP in rupees').fill('499');
    await page.getByRole('button', { name: 'Save the sizes and colours' }).click();
    await expect(bar(page)).toContainText('The sizes and colours are saved.');
    await expect(first.getByRole('group', { name: 'Navy' })).toBeVisible();
    await expect(page.getByText('Before it can be on sale, it needs a price for each size and a photo.')).toBeVisible();
    await fine(page);

    // its price and stock are on the page for them, which the hint above the sizes links to
    await page.getByRole('region', { name: 'Sizes and colours' }).getByRole('link', { name: 'Stock and prices' }).click();
    await expect(heading(page)).toHaveText('Stock and prices');
    await page.getByLabel(`Price, ₹ for ${line}`).fill('399');
    await page.getByLabel(`In stock of ${line}`).fill('12');
    await page.getByRole('button', { name: `Save ${line}` }).click();
    await expect(bar(page)).toContainText(`Saved: ${line}.`);
    await fine(page);
    await page.getByRole('link', { name, exact: true }).click();
    await expect(heading(page)).toHaveText(name);
    await expect(page.getByText('Before it can be on sale, it needs a photo.')).toBeVisible();

    // a photo
    await page.getByLabel('Photo', { exact: true }).setInputFiles({
      name: 'umbrella.png',
      mimeType: 'image/png',
      buffer: await photo(page),
    });
    await page.getByLabel('What the photo shows').last().fill('The test umbrella, open');
    await page.getByRole('button', { name: 'Add the photo' }).click();
    await expect(bar(page)).toContainText('The photo is added.');
    const photos = page.getByRole('list', { name: 'Photos, in their order' });
    await expect(photos.getByRole('listitem')).toHaveCount(1);
    await expect(photos.getByText('The test umbrella, open')).toBeVisible();
    await expect(page.getByText('It has everything it needs to go on sale.')).toBeVisible();
    await fine(page);

    // on sale, and off again so that the shop does not show it
    await page.getByRole('button', { name: 'Put it on sale' }).click();
    await expect(bar(page)).toContainText(`“${name}” is on sale now.`);
    await expect(page.getByRole('heading', { level: 2, name: 'On sale' })).toBeFocused();
    await expect(page.getByText('Shoppers can find it and buy it.')).toBeVisible();
    await page.getByRole('button', { name: 'Take it off sale' }).click();
    await expect(bar(page)).toContainText(`“${name}” is off sale now.`);
    await expect(page.getByRole('heading', { level: 2, name: 'Off sale' })).toBeFocused();
    await expect(page.getByRole('button', { name: 'Put it on sale again' })).toBeVisible();

    // a video, now that the shop does not show the product; one screen size is enough, as the server prepares one
    // video at a time
    if (!isMobile) {
      // the tests run in the folder "frontend", next to the sample videos of the server
      await page.getByLabel('Video', { exact: true }).setInputFiles('../backend/src/main/resources/sample/media/umbrella.mp4');
      await page.getByLabel('What the video shows').fill('Opening the test umbrella');
      await page.getByRole('button', { name: 'Add the video' }).click();
      await expect(bar(page)).toContainText('The video is added.', { timeout: 180_000 });
      const videos = page.getByRole('list', { name: 'Videos, in their order' });
      await expect(videos.getByRole('listitem')).toHaveCount(1);
      await expect(videos.getByText('Opening the test umbrella', { exact: true })).toBeVisible();
      await fine(page);

      await videos.getByRole('button', { name: 'Change video 1' }).click();
      await videos.getByLabel('What the video shows').fill('Opening the test umbrella with one hand');
      await videos.getByRole('button', { name: 'Save' }).click();
      await expect(bar(page)).toContainText('The video is changed.');
      await expect(videos.getByText('Opening the test umbrella with one hand', { exact: true })).toBeVisible();

      await videos.getByRole('button', { name: 'Remove video 1' }).click();
      await videos.getByRole('button', { name: 'Yes, remove it' }).click();
      await expect(bar(page)).toContainText('The video is removed.');
      await expect(page.getByText('No videos yet.')).toBeVisible();
    }

    // a 3D model: first a file that is none, which this website and then the server turn away, then a real one
    const model = page.getByRole('region', { name: '3D model' });
    await page.getByRole('navigation', { name: 'Parts of the product' }).getByRole('link', { name: '3D model' }).click();
    await expect(page.getByRole('heading', { level: 2, name: '3D model' })).toBeFocused();
    await expect(model.getByText('No 3D model yet.')).toBeVisible();
    const file = model.getByLabel('3D model', { exact: true });
    await file.setInputFiles({ name: 'umbrella.stl', mimeType: 'model/stl', buffer: Buffer.from('solid umbrella') });
    await model.getByRole('button', { name: 'Add the 3D model' }).click();
    await expect(model.getByText('Please choose a 3D model in the glTF binary format: a .glb file.')).toBeVisible();
    await file.setInputFiles({ name: 'umbrella.glb', mimeType: 'model/gltf-binary', buffer: Buffer.from('not a model') });
    await model.getByRole('button', { name: 'Add the 3D model' }).click();
    await expect(model.getByText('Please choose a 3D model in the glTF binary format: a .glb file.')).toBeVisible({
      timeout: 30_000,
    });
    await expect(model.getByText('No 3D model yet.')).toBeVisible();

    // the tests run in the folder "frontend", next to the sample models of the server
    await file.setInputFiles('../backend/src/main/resources/sample/models/bottle.glb');
    await model.getByLabel('What the model shows').fill('The test umbrella, closed');
    await model.getByRole('button', { name: 'Add the 3D model' }).click();
    // the server reads the whole model before it keeps it
    await expect(bar(page)).toContainText('The 3D model is added.', { timeout: 30_000 });
    await expect(model.getByText('The test umbrella, closed', { exact: true })).toBeVisible();
    await expect(model.getByText(/\b1\.0 MB\b/)).toBeVisible();
    await expect(model.getByText('Its colours: Teal, Orange and Black.')).toBeVisible();
    // the product is navy, which the model does not have
    await expect(model.getByText('Not in the model: Navy. Shoppers who choose it see')).toBeVisible();
    await expect(model.getByRole('heading', { level: 3 })).toHaveText('Put another 3D model in its place');
    await fine(page);

    await model.getByRole('button', { name: 'Change', exact: true }).click();
    await expect(model.getByLabel('What the model shows').first()).toBeFocused();
    await model.getByLabel('What the model shows').first().fill('The test umbrella, closed, from every side');
    await model.getByRole('button', { name: 'Save' }).click();
    await expect(bar(page)).toContainText('The 3D model is changed.');
    await expect(model.getByText('The test umbrella, closed, from every side', { exact: true })).toBeVisible();
    await expect(model.getByRole('button', { name: 'Change', exact: true })).toBeFocused();

    await model.getByRole('button', { name: 'Remove', exact: true }).click();
    await expect(model.getByText('Remove the 3D model?')).toBeVisible();
    await expect(model.getByRole('button', { name: 'Yes, remove it' })).toBeFocused();
    await model.getByRole('button', { name: 'Yes, remove it' }).click();
    await expect(bar(page)).toContainText('The 3D model is removed.');
    await expect(model.getByText('No 3D model yet.')).toBeVisible();
    await expect(file).toBeFocused();

    // the list finds it by its SKU
    await open(page, `${ADMIN}/products?q=${encodeURIComponent(sku)}`);
    await expect(page.getByRole('list', { name: 'Products', exact: true }).getByRole('link', { name, exact: true })).toBeVisible();
    await fine(page);
  });

  test('made in one kind only has no colour to choose, and says how many are left', async ({ page }, info) => {
    const unique = uniqueOf(info);
    const name = `Test notebook ${unique}`;
    await asSampleOwner(page);
    const key = decodeURIComponent((await page.context().cookies(ADMIN)).find((c) => c.name === 'XSRF-TOKEN')?.value ?? '');
    const send = async (method: 'post' | 'put', path: string, data: object) => {
      const answer = await page.request[method](`${ADMIN}/api/admin${path}`, { headers: { 'x-xsrf-token': key }, data });
      expect(answer.ok(), await answer.text()).toBe(true);
      return answer.json();
    };

    // as the admin website makes it: one size without a colour or a size name
    const fresh = await (await page.request.get(`${ADMIN}/api/admin/products/new`)).json();
    const departments = await (await page.request.get(`${ADMIN}/api/admin/departments`)).json();
    let made = await send('post', '/products', {
      ...fresh,
      department: departments[0].id,
      name,
      summary: 'Ruled pages for school and work.',
      label: {
        ...fresh.label,
        countryOfOrigin: 'India',
        commonName: 'Notebook',
        netQuantity: '1 notebook',
        makerName: 'Test Paper Works',
        makerAddress: '12 Test Road, Pune 411001',
        careName: 'Test care desk',
        careAddress: '12 Test Road, Pune 411001',
        carePhone: '+91 20 1234 5678',
        careEmail: 'care@example.com',
      },
    });
    made = await send('put', `/products/${made.id}/variants`, {
      variants: [{ id: 0, sku: `TEST-${unique}`.toUpperCase(), colour: '', colourHex: '', size: '', mrp: 120 }],
    });
    const variant = made.variants[0].id;
    await send('put', `/prices/${variant}`, { price: 99 });
    await send('put', `/stock/${variant}`, { left: 2 });
    const added = await page.request.post(`${ADMIN}/api/admin/products/${made.id}/photos`, {
      headers: { 'x-xsrf-token': key },
      multipart: { file: { name: 'notebook.png', mimeType: 'image/png', buffer: await photo(page) }, alt: 'The test notebook' },
    });
    expect(added.ok(), await added.text()).toBe(true);
    made = await send('put', `/products/${made.id}/state`, { state: 'live' });

    try {
      await open(page, `/p/${made.slug}`);
      await expect(heading(page)).toHaveText(name);
      // no empty "Colour:" with a round button that has no name
      await expect(page.getByRole('group', { name: 'Colour' })).toHaveCount(0);
      await expect(page.getByText(/^Colour:/)).toHaveCount(0);
      await expect(page.getByText('Only 2 left', { exact: true })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Add to cart' })).toBeEnabled();
      await usableByEverybody(page);
    } finally {
      // off sale again, so that the shop does not show it
      await send('put', `/products/${made.id}/state`, { state: 'stopped' });
    }
  });

});

test.describe('a product that is not there', () => {
  // the server answers 404 for it
  test.use({ expected: /\b404\b/ });

  test('says so, without a button that cannot help', async ({ page }) => {
    await asSampleOwner(page);
    await open(page, `${ADMIN}/products/999999999`);
    await expect(page.getByText('This product does not exist any more.')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Try again' })).toHaveCount(0);
    await open(page, `${ADMIN}/products/umbrella`);
    await expect(page.getByText('There is no such product.')).toBeVisible();
  });
});

test('the search learns new words and forgets them again', async ({ page }, info) => {
  // letters only, as shoppers type words: the time in letters, and the screen size
  const letters = [...Date.now().toString(26)].map((d) => String.fromCharCode(97 + parseInt(d, 26))).join('');
  const word = `zq${letters}${screen(info)}`;
  await asSampleOwner(page);
  await open(page, `${ADMIN}/search`);
  await expect(heading(page)).toHaveText('Search');
  await fine(page);

  const known = page.getByRole('region', { name: 'Words the search knows' });
  await page.getByRole('button', { name: 'Teach the search new words', exact: true }).click();
  await page.getByLabel('What these words are').selectOption({ label: 'Means the same as' });
  await page.getByLabel('The words, with commas between them').fill(word);
  await page.getByLabel('What they mean').fill('kurta');
  await page.getByRole('button', { name: 'Teach the search', exact: true }).click();
  await expect(bar(page)).toContainText('The search knows the new words now.');
  const taught = known.getByRole('listitem').filter({ hasText: word });
  await expect(taught).toContainText('means kurta');
  await fine(page);

  // the shop understands it at once
  await page.getByLabel('Words to try').fill(word);
  await page.getByRole('button', { name: 'Try', exact: true }).click();
  await expect(page.getByRole('list', { name: 'The first products it shows' })).toContainText(/kurta/i);

  await taught.getByRole('button', { name: `Remove: ${word}` }).click();
  await page.getByRole('button', { name: 'Yes, forget them' }).click();
  await expect(bar(page)).toContainText('The search has forgotten those words.');
  await expect(known.getByRole('listitem').filter({ hasText: word })).toHaveCount(0);
});
